package com.autolog.server.domain.order.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autolog.server.domain.account.entity.Account;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class FxOrderTest {

	private static final Instant NOW = Instant.parse("2026-12-31T00:00:00Z");

	@Test
	void 지정가_주문은_PENDING으로_만들어진다() {
		FxOrder order = limitBuy("1360.00");

		assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
		assertThat(order.getOrderType()).isEqualTo(OrderType.LIMIT);
		assertThat(order.getTargetRate()).isEqualByComparingTo("1360.00");
		assertThat(order.getClosedAt()).isNull();
	}

	@Test
	void 목표환율이_0_이하면_만들_수_없다() {
		assertThatThrownBy(() -> limitBuy("0"))
				.isInstanceOf(BusinessException.class)
				.extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT);
	}

	@Test
	void 매수는_적용환율이_목표환율_이하이면_도달로_본다() {
		FxOrder order = limitBuy("1360.00");

		assertThat(order.isTargetReached(new BigDecimal("1359.99999999"))).isTrue();
		assertThat(order.isTargetReached(new BigDecimal("1360.00000000"))).isTrue();
		assertThat(order.isTargetReached(new BigDecimal("1360.00000001"))).isFalse();
	}

	@Test
	void 시장가_주문에는_목표환율_판정을_쓸_수_없다() {
		FxOrder order = FxOrder.marketBuy(1L, krwAccount(), CurrencyCode.USD, new BigDecimal("10000"));

		assertThatThrownBy(() -> order.isTargetReached(BigDecimal.ONE)).isInstanceOf(BusinessException.class);
	}

	@Test
	void 취소하면_CANCELLED가_되고_종결_시각이_남는다() {
		FxOrder order = limitBuy("1360.00");

		order.cancel(NOW);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
		assertThat(order.getClosedAt()).isEqualTo(NOW);
	}

	@Test
	void 실패하면_사유와_종결_시각이_남는다() {
		FxOrder order = limitBuy("1360.00");

		order.fail("INSUFFICIENT_BALANCE", NOW);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
		assertThat(order.getFailureReason()).isEqualTo("INSUFFICIENT_BALANCE");
		assertThat(order.getClosedAt()).isEqualTo(NOW);
	}

	@Test
	void 종결된_주문은_다시_취소_실패_체결할_수_없다() {
		FxOrder order = limitBuy("1360.00");
		order.cancel(NOW);

		assertNotPending(() -> order.cancel(NOW));
		assertNotPending(() -> order.fail("X", NOW));
		assertNotPending(() -> order.complete(new FxOrder.Execution(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO,
				BigDecimal.ZERO, "TEST", NOW, BigDecimal.ONE, "tx"), NOW));
	}

	private static void assertNotPending(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
		assertThatThrownBy(call)
				.isInstanceOf(BusinessException.class)
				.extracting("errorCode").isEqualTo(ErrorCode.ORDER_NOT_PENDING);
	}

	private static FxOrder limitBuy(String targetRate) {
		return FxOrder.limitBuy(1L, krwAccount(), CurrencyCode.USD, new BigDecimal(targetRate), new BigDecimal("100000"));
	}

	private static Account krwAccount() {
		return Account.openUserAccount(1L, CurrencyCode.KRW);
	}
}
