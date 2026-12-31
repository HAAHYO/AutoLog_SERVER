package com.autolog.server.domain.order.service;

import com.autolog.server.domain.account.entity.AccountType;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.domain.rate.service.AppliedRateCalculator;
import com.autolog.server.domain.rate.service.CurrentRateProvider;
import com.autolog.server.domain.rate.service.FxRateProperties;
import com.autolog.server.domain.rate.service.RateQuote;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.FxSide;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지정가 주문 체결과 실패 처리 트랜잭션. 계좌 락은 바깥({@code LimitOrderExecutionFacade})에서 잡는다.
 *
 * <p>멱등하다: 같은 체결 요청이 여러 번 와도 주문이 PENDING이 아니면 건너뛴다. 동시에 두 번 오면 계좌 락이 순서를 정하고,
 * 락이 뚫려도 {@code @Version}과 거래 묶음 id({@code limit-order:{orderId}}, 기본키)가 두 번째 커밋을 막는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LimitOrderExecutionService {

	private static final String TX_GROUP_PREFIX = "limit-order:";

	private final FxOrderRepository fxOrderRepository;
	private final AccountRepository accountRepository;
	private final CurrentRateProvider rateProvider;
	private final FxRateProperties rateProperties;
	private final AppliedRateCalculator appliedRateCalculator;
	private final MarketBuyCalculator buyCalculator;
	private final BuyLedgerPoster buyLedgerPoster;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	public enum Outcome {
		/** 체결함 */
		COMPLETED,
		/** 체결 시점 시세로는 목표환율에 못 미쳐 인덱스에 되돌림 */
		NOT_REACHED,
		/** 체결 시점에 쓸 수 있는 시세가 없어(오래됨, Redis 장애) 판정하지 못하고 인덱스에 되돌림 */
		DEFERRED,
		/** 이미 종결됐거나 없는 주문 (중복 메시지) */
		SKIPPED,
		/** FAILED로 바꿈 */
		FAILED
	}

	/**
	 * 체결 시점의 최신 시세(신선도 10초, Q11)로 적용환율을 다시 계산해 BigDecimal로 목표환율과 비교한다(Q12).
	 * 도달했으면 원장 전기, 잔액 갱신, 주문 COMPLETED를 한 트랜잭션에서 한다.
	 *
	 * @param lockedAccountId 호출한 쪽이 락을 잡은 계좌. 주문의 출금 계좌와 다르면 락이 보호하지 못하므로 체결하지 않는다
	 * @throws BusinessException 잔액 부족 등 비즈니스 실패는 그대로 던진다(트랜잭션 롤백). 호출한 쪽이 {@link #fail}로 기록한다
	 */
	@Transactional
	public Outcome execute(Long orderId, Long lockedAccountId) {
		FxOrder order = fxOrderRepository.findById(orderId).orElse(null);
		if (order == null || !order.isPending()) {
			log.info("Skipped order execution (not pending): {}", orderId);
			return Outcome.SKIPPED;
		}
		Long krwAccountId = order.getAccount().getId();
		if (!krwAccountId.equals(lockedAccountId)) {
			log.error("Skipped order execution (locked account mismatch): order={}, locked={}, debit={}",
					orderId, lockedAccountId, krwAccountId);
			return Outcome.SKIPPED;
		}

		RateQuote quote;
		try {
			quote = rateProvider.getQuote(order.getTargetCurrency());
		} catch (BusinessException e) {
			if (e.getErrorCode() != ErrorCode.RATE_UNAVAILABLE) {
				throw e;
			}
			// 우리 쪽 시세 공급 문제로 고객 주문을 FAILED로 만들지 않는다. PENDING 그대로 두고 다음 매칭을 기다린다
			log.warn("Deferred order execution (rate unavailable): order={} - {}", orderId, e.getMessage());
			eventPublisher.publishEvent(LimitOrderIndexEvent.Indexed.of(order));
			return Outcome.DEFERRED;
		}
		BigDecimal preferentialRate = rateProperties.defaultPreferentialRate();
		BigDecimal appliedRate = appliedRateCalculator.calculate(quote.baseRate(), quote.spreadRate(), preferentialRate,
				FxSide.BUY);
		if (!order.isTargetReached(appliedRate)) {
			// 매칭 뒤에 시세가 되돌아갔거나, double score 반올림으로 꺼내진 경계 주문. 커밋 뒤 인덱스에 다시 넣는다
			eventPublisher.publishEvent(LimitOrderIndexEvent.Indexed.of(order));
			return Outcome.NOT_REACHED;
		}

		MarketBuyCalculator.Result result = buyCalculator.calculate(order.getKrwAmount(), quote, preferentialRate);
		Long foreignAccountId = accountRepository
				.findByUserIdAndCurrencyAndType(order.getUserId(), order.getTargetCurrency(), AccountType.USER)
				.orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND,
						"입금 계좌가 없습니다(등록할 때 개설됨): order=" + orderId))
				.getId();
		String txGroupId = buyLedgerPoster.post(TX_GROUP_PREFIX + orderId, krwAccountId, foreignAccountId,
				order.getTargetCurrency(), order.getKrwAmount(), result);
		order.complete(new FxOrder.Execution(quote.baseRate(), result.appliedRate(), quote.spreadRate(), preferentialRate,
				quote.source(), quote.observedAt(), result.foreignAmount(), txGroupId), Instant.now(clock));
		// 매칭할 때 이미 꺼냈지만, 그 사이 재구축이 다시 넣었을 수 있다
		eventPublisher.publishEvent(LimitOrderIndexEvent.Removed.of(order));
		log.info("Limit order completed: order={}, appliedRate={}", orderId, result.appliedRate());
		return Outcome.COMPLETED;
	}

	/** FAILED로 바꾼다. 이미 종결된 주문(예: 먼저 체결됨)은 덮어쓰지 않고 건너뛴다. */
	@Transactional
	public Outcome fail(Long orderId, String reason) {
		FxOrder order = fxOrderRepository.findById(orderId).orElse(null);
		if (order == null || !order.isPending()) {
			log.info("Skipped order failure (not pending): {}", orderId);
			return Outcome.SKIPPED;
		}
		order.fail(reason, Instant.now(clock));
		eventPublisher.publishEvent(LimitOrderIndexEvent.Removed.of(order));
		// 알림 채널(PRODUCT ④)은 아직 없다. 실패는 로그와 주문 조회 API의 failureReason으로 확인한다
		log.warn("Limit order failed: order={}, reason={}", orderId, reason);
		return Outcome.FAILED;
	}
}
