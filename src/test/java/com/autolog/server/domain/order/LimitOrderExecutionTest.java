package com.autolog.server.domain.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.autolog.server.domain.account.dto.request.DepositRequest;
import com.autolog.server.domain.account.entity.Account;
import com.autolog.server.domain.account.entity.AccountType;
import com.autolog.server.domain.account.facade.DepositFacade;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.domain.ledger.repository.LedgerEntryRepository;
import com.autolog.server.domain.ledger.service.LedgerReconciliationService;
import com.autolog.server.domain.order.dto.request.LimitBuyRequest;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.facade.LimitOrderExecutionFacade;
import com.autolog.server.domain.order.facade.LimitOrderFacade;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.domain.order.service.LimitOrderExecutionService.Outcome;
import com.autolog.server.domain.order.service.LimitOrderService;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * 지정가 체결 트랜잭션 (H2, 고정 시세 USD 1350 / 스프레드 1.75% → 매수 적용환율 1373.625).
 * Kafka 없이 체결 Facade를 직접 부른다. 메시지 경로는 LimitOrderPipelineIntegrationTest에서 본다.
 */
@SpringBootTest
@ActiveProfiles("test")
class LimitOrderExecutionTest {

	private static final AtomicLong USER_SEQ = new AtomicLong(7000);

	@Autowired
	private DepositFacade depositFacade;

	@Autowired
	private LimitOrderFacade limitOrderFacade;

	@Autowired
	private LimitOrderService limitOrderService;

	@Autowired
	private LimitOrderExecutionFacade executionFacade;

	@Autowired
	private FxOrderRepository fxOrderRepository;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private LedgerEntryRepository ledgerEntryRepository;

	@Autowired
	private LedgerReconciliationService reconciliationService;

	@Test
	void 적용환율이_목표환율_이하이면_체결되고_원장과_잔액이_맞는다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "200000");
		long orderId = register(userId, "100000", "1373.625");

		assertThat(execute(userId, orderId)).isEqualTo(Outcome.COMPLETED);

		FxOrder order = fxOrderRepository.findById(orderId).orElseThrow();
		assertThat(order.getStatus()).isEqualTo(OrderStatus.COMPLETED);
		assertThat(order.getAppliedRate()).isEqualByComparingTo("1373.625");
		assertThat(order.getBaseRate()).isEqualByComparingTo("1350.00");
		assertThat(order.getRateSource()).isEqualTo("CONFIGURED");
		// 100000 / 1373.625 = 72.80 (내림)
		assertThat(order.getForeignAmount()).isEqualByComparingTo("72.80");
		assertThat(order.getTxGroupId()).isEqualTo("limit-order:" + orderId);
		assertThat(order.getExecutedAt()).isNotNull();
		assertThat(order.getClosedAt()).isEqualTo(order.getExecutedAt());

		assertThat(account(userId, CurrencyCode.KRW).getBalance()).isEqualByComparingTo("100000");
		assertThat(account(userId, CurrencyCode.USD).getBalance()).isEqualByComparingTo("72.80");
		assertThat(ledgerEntryRepository.findAllByTxGroupIdOrderByIdAsc(order.getTxGroupId())).hasSize(5);
		assertReconciled(userId);
	}

	@Test
	void 같은_체결_요청이_다시_와도_한_번만_체결된다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "200000");
		long orderId = register(userId, "100000", "1400");

		assertThat(execute(userId, orderId)).isEqualTo(Outcome.COMPLETED);
		assertThat(execute(userId, orderId)).isEqualTo(Outcome.SKIPPED);

		assertThat(account(userId, CurrencyCode.KRW).getBalance()).isEqualByComparingTo("100000");
		assertReconciled(userId);
	}

	@Test
	void 같은_주문을_동시에_체결해도_한_번만_체결된다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "1000000");
		long orderId = register(userId, "100000", "1400");

		ExecutorService pool = Executors.newFixedThreadPool(4);
		List<Future<Outcome>> results = new ArrayList<>();
		try {
			Callable<Outcome> task = () -> execute(userId, orderId);
			for (int i = 0; i < 4; i++) {
				results.add(pool.submit(task));
			}
			List<Outcome> outcomes = new ArrayList<>();
			for (Future<Outcome> result : results) {
				outcomes.add(result.get());
			}
			assertThat(outcomes).containsOnlyOnce(Outcome.COMPLETED).containsOnly(Outcome.COMPLETED, Outcome.SKIPPED);
		} finally {
			pool.shutdownNow();
		}
		assertThat(account(userId, CurrencyCode.KRW).getBalance()).isEqualByComparingTo("900000");
		assertReconciled(userId);
	}

	@Test
	void 체결_시점_적용환율이_목표환율보다_높으면_체결하지_않고_PENDING으로_둔다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "200000");
		long orderId = register(userId, "100000", "1373.62499999");

		assertThat(execute(userId, orderId)).isEqualTo(Outcome.NOT_REACHED);

		assertThat(fxOrderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
		assertThat(account(userId, CurrencyCode.KRW).getBalance()).isEqualByComparingTo("200000");
	}

	@Test
	void 잔액이_부족하면_FAILED가_되고_잔액과_원장은_그대로다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "50000");
		long orderId = register(userId, "100000", "1400");

		assertThat(execute(userId, orderId)).isEqualTo(Outcome.FAILED);

		FxOrder order = fxOrderRepository.findById(orderId).orElseThrow();
		assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
		assertThat(order.getFailureReason()).isEqualTo("INSUFFICIENT_BALANCE");
		assertThat(order.getTxGroupId()).isNull();
		assertThat(account(userId, CurrencyCode.KRW).getBalance()).isEqualByComparingTo("50000");
		assertThat(ledgerEntryRepository.findAllByTxGroupIdOrderByIdAsc("limit-order:" + orderId)).isEmpty();
		assertReconciled(userId);
	}

	@Test
	void 취소된_주문은_체결하지_않는다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "200000");
		long orderId = register(userId, "100000", "1400");
		limitOrderService.cancel(userId, orderId);

		assertThat(execute(userId, orderId)).isEqualTo(Outcome.SKIPPED);

		assertThat(fxOrderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
		assertThat(account(userId, CurrencyCode.KRW).getBalance()).isEqualByComparingTo("200000");
	}

	@Test
	void 재시도를_다_쓴_보상_처리는_체결된_주문을_덮어쓰지_않는다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "200000");
		long completed = register(userId, "100000", "1400");
		long pending = register(userId, "10000", "1300");
		execute(userId, completed);

		Long krwAccountId = account(userId, CurrencyCode.KRW).getId();
		assertThat(executionFacade.failAfterRetries(completed, krwAccountId)).isEqualTo(Outcome.SKIPPED);
		assertThat(executionFacade.failAfterRetries(pending, krwAccountId)).isEqualTo(Outcome.FAILED);

		assertThat(fxOrderRepository.findById(completed).orElseThrow().getStatus()).isEqualTo(OrderStatus.COMPLETED);
		FxOrder failed = fxOrderRepository.findById(pending).orElseThrow();
		assertThat(failed.getStatus()).isEqualTo(OrderStatus.FAILED);
		assertThat(failed.getFailureReason()).isEqualTo("EXECUTION_RETRY_EXHAUSTED");
	}

	@Test
	void 메시지의_계좌가_주문의_출금_계좌와_다르면_체결하지_않는다() {
		long userId = USER_SEQ.incrementAndGet();
		deposit(userId, "200000");
		long orderId = register(userId, "100000", "1400");

		assertThat(executionFacade.execute(orderId, account(userId, CurrencyCode.USD).getId())).isEqualTo(Outcome.SKIPPED);

		assertThat(fxOrderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
	}

	private Outcome execute(long userId, long orderId) {
		return executionFacade.execute(orderId, account(userId, CurrencyCode.KRW).getId());
	}

	private void deposit(long userId, String amount) {
		depositFacade.deposit(userId, "dep-" + amount, new DepositRequest(new BigDecimal(amount)));
	}

	private long register(long userId, String krwAmount, String targetRate) {
		// 키 형식은 [A-Za-z0-9_-]라서 소수점을 바꾼다
		return limitOrderFacade.register(userId, "limit-" + krwAmount + "-" + targetRate.replace('.', '_'),
				new LimitBuyRequest(CurrencyCode.USD, new BigDecimal(krwAmount), new BigDecimal(targetRate))).orderId();
	}

	private Account account(long userId, CurrencyCode currency) {
		return accountRepository.findByUserIdAndCurrencyAndType(userId, currency, AccountType.USER).orElseThrow();
	}

	private void assertReconciled(long userId) {
		for (CurrencyCode currency : List.of(CurrencyCode.KRW, CurrencyCode.USD)) {
			assertThat(reconciliationService.reconcileAccount(account(userId, currency).getId()).matched()).isTrue();
		}
		assertThat(reconciliationService.verifyCurrencyBalances()).allSatisfy(b -> assertThat(b.balanced()).isTrue());
	}
}
