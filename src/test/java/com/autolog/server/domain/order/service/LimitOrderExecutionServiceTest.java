package com.autolog.server.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.autolog.server.domain.account.entity.Account;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.domain.order.service.LimitOrderExecutionService.Outcome;
import com.autolog.server.domain.rate.service.AppliedRateCalculator;
import com.autolog.server.domain.rate.service.CurrentRateProvider;
import com.autolog.server.domain.rate.service.FxRateProperties;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/** H2 통합 테스트(LimitOrderExecutionTest)로 만들기 어려운 시세 장애 경로. */
class LimitOrderExecutionServiceTest {

	private static final long ORDER_ID = 1L;
	private static final long KRW_ACCOUNT_ID = 10L;

	private final FxOrderRepository fxOrderRepository = mock(FxOrderRepository.class);
	private final CurrentRateProvider rateProvider = mock(CurrentRateProvider.class);
	private final BuyLedgerPoster buyLedgerPoster = mock(BuyLedgerPoster.class);
	private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
	private final AppliedRateCalculator appliedRateCalculator = new AppliedRateCalculator();
	private final LimitOrderExecutionService service = new LimitOrderExecutionService(fxOrderRepository,
			mock(AccountRepository.class), rateProvider, new FxRateProperties(Map.of(), Map.of(), null, null),
			appliedRateCalculator, new MarketBuyCalculator(appliedRateCalculator), buyLedgerPoster, eventPublisher,
			Clock.fixed(Instant.parse("2026-12-31T00:00:00Z"), ZoneOffset.UTC));

	@Test
	void 쓸_수_있는_시세가_없으면_PENDING으로_두고_인덱스에_되돌린다() {
		FxOrder order = pendingOrder();
		given(fxOrderRepository.findById(ORDER_ID)).willReturn(Optional.of(order));
		given(rateProvider.getQuote(CurrencyCode.USD)).willThrow(new BusinessException(ErrorCode.RATE_UNAVAILABLE));

		assertThat(service.execute(ORDER_ID, KRW_ACCOUNT_ID)).isEqualTo(Outcome.DEFERRED);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
		verify(eventPublisher).publishEvent(any(LimitOrderIndexEvent.Indexed.class));
		verify(buyLedgerPoster, never()).post(any(), any(), any(), any(), any(), any());
	}

	@Test
	void 시세_없음이_아닌_시세_오류는_그대로_던져_재시도하게_한다() {
		given(fxOrderRepository.findById(ORDER_ID)).willReturn(Optional.of(pendingOrder()));
		given(rateProvider.getQuote(CurrencyCode.USD)).willThrow(new BusinessException(ErrorCode.INVALID_RATE_PARAMETER));

		assertThatThrownBy(() -> service.execute(ORDER_ID, KRW_ACCOUNT_ID)).isInstanceOf(BusinessException.class);
	}

	private static FxOrder pendingOrder() {
		Account krwAccount = Account.openUserAccount(1L, CurrencyCode.KRW);
		ReflectionTestUtils.setField(krwAccount, "id", KRW_ACCOUNT_ID);
		FxOrder order = FxOrder.limitBuy(1L, krwAccount, CurrencyCode.USD, new BigDecimal("1400"), new BigDecimal("100000"));
		ReflectionTestUtils.setField(order, "id", ORDER_ID);
		return order;
	}
}
