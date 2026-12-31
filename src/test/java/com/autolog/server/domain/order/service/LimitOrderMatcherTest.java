package com.autolog.server.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.cache.LimitOrderIndex;
import com.autolog.server.domain.order.messaging.OrderMatchedMessage;
import com.autolog.server.domain.order.messaging.OrderMatchedPublisher;
import com.autolog.server.domain.rate.service.AppliedRateCalculator;
import com.autolog.server.domain.rate.service.FxRateProperties;
import com.autolog.server.domain.rate.service.LatestRateUpdated;
import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;

class LimitOrderMatcherTest {

	private static final Instant NOW = Instant.parse("2026-12-31T00:00:10Z");

	private final LimitOrderIndex index = mock(LimitOrderIndex.class);
	private final OrderMatchedPublisher publisher = mock(OrderMatchedPublisher.class);
	private final LimitOrderMatcher matcher = new LimitOrderMatcher(index, publisher, new AppliedRateCalculator(),
			new FxRateProperties(Map.of(), Map.of(CurrencyCode.USD, new BigDecimal("0.0175")), null, null),
			Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void 틱의_매수_적용환율_이상을_목표로_한_주문을_꺼내_계좌_키로_발행한다() {
		// 1350 × (1 + 0.0175) = 1373.625
		given(index.pollReachable(eq(CurrencyCode.USD), any(), anyInt()))
				.willReturn(List.of(new IndexedOrder(10L, 100L), new IndexedOrder(11L, 101L)), List.of());

		matcher.onLatestRateUpdated(tick("1350"));

		verify(index, times(2)).pollReachable(eq(CurrencyCode.USD),
				argThat(rate -> rate.compareTo(new BigDecimal("1373.625")) == 0), eq(LimitOrderMatcher.BATCH_SIZE));
		ArgumentCaptor<OrderMatchedMessage> sent = ArgumentCaptor.forClass(OrderMatchedMessage.class);
		verify(publisher, times(2)).publish(sent.capture());
		assertThat(sent.getAllValues()).extracting(OrderMatchedMessage::orderId).containsExactly(10L, 11L);
		assertThat(sent.getAllValues()).extracting(OrderMatchedMessage::accountId).containsExactly(100L, 101L);
		assertThat(sent.getValue().matchedBaseRate()).isEqualByComparingTo("1350");
		assertThat(sent.getValue().matchedAt()).isEqualTo(NOW);
	}

	@Test
	void 빈_결과가_나올_때까지_다음_배치를_더_꺼낸다() {
		List<IndexedOrder> full = LongStream.range(0, LimitOrderMatcher.BATCH_SIZE)
				.mapToObj(id -> new IndexedOrder(id, 1L)).toList();
		// 두 번째 배치는 형식이 틀린 멤버가 걸러져 BATCH_SIZE보다 작아도 후보가 더 있을 수 있다
		given(index.pollReachable(eq(CurrencyCode.USD), any(), anyInt()))
				.willReturn(full, List.of(new IndexedOrder(999L, 1L)), List.of(new IndexedOrder(1000L, 1L)), List.of());

		matcher.onLatestRateUpdated(tick("1350"));

		verify(index, times(4)).pollReachable(eq(CurrencyCode.USD), any(), anyInt());
		verify(publisher, times(LimitOrderMatcher.BATCH_SIZE + 2)).publish(any());
	}

	@Test
	void 틱_하나에서는_최대_배치_수까지만_꺼낸다() {
		given(index.pollReachable(eq(CurrencyCode.USD), any(), anyInt())).willReturn(List.of(new IndexedOrder(1L, 1L)));

		matcher.onLatestRateUpdated(tick("1350"));

		verify(index, times(LimitOrderMatcher.MAX_BATCHES_PER_TICK)).pollReachable(eq(CurrencyCode.USD), any(), anyInt());
	}

	@Test
	void 스프레드율이_없는_통화는_매칭하지_않는다() {
		matcher.onLatestRateUpdated(new LatestRateUpdated(
				new RateSnapshot(CurrencyCode.EUR, new BigDecimal("1480"), NOW, "TEST")));

		verify(index, never()).pollReachable(any(), any(), anyInt());
	}

	@Test
	void Redis나_발행이_실패해도_예외를_밖으로_던지지_않는다() {
		given(index.pollReachable(eq(CurrencyCode.USD), any(), anyInt()))
				.willThrow(new RedisConnectionFailureException("down"));
		matcher.onLatestRateUpdated(tick("1350"));

		given(index.pollReachable(eq(CurrencyCode.USD), any(), anyInt()))
				.willReturn(List.of(new IndexedOrder(1L, 1L), new IndexedOrder(2L, 1L)), List.of());
		org.mockito.BDDMockito.willThrow(new IllegalStateException("send failed")).given(publisher).publish(any());
		matcher.onLatestRateUpdated(tick("1350"));

		// 한 건이 실패해도 나머지는 계속 보낸다
		verify(publisher, times(2)).publish(any());
	}

	@Test
	void 예상하지_못한_오류도_시세_수신으로_번지지_않는다() {
		given(index.pollReachable(eq(CurrencyCode.USD), any(), anyInt()))
				.willThrow(new StringIndexOutOfBoundsException("bad member"));

		matcher.onLatestRateUpdated(tick("1350"));

		verify(publisher, never()).publish(any());
	}

	private static LatestRateUpdated tick(String baseRate) {
		return new LatestRateUpdated(new RateSnapshot(CurrencyCode.USD, new BigDecimal(baseRate), NOW, "TEST"));
	}
}
