package com.autolog.server.domain.rate.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.RedisConnectionFailureException;

class RateStreamServiceTest {

	private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");

	private final LatestRateCache cache = mock(LatestRateCache.class);
	private final RateSseService sseService = new RateSseService(cache, new RateSseProperties(Duration.ofMinutes(1), null));
	private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
	private final RateStreamService streamService = new RateStreamService(cache, sseService, eventPublisher,
			Clock.fixed(T0.plusSeconds(10), ZoneOffset.UTC));

	@Test
	void SSE에는_통화별로_더_최신인_틱만_보낸다() {
		assertThat(sseService.broadcastIfNewer(usd("1350.10", T0.plusSeconds(2)))).isTrue();
		assertThat(sseService.broadcastIfNewer(usd("1350.00", T0.plusSeconds(1)))).isFalse();
		assertThat(sseService.broadcastIfNewer(usd("1350.20", T0.plusSeconds(2)))).isFalse();
		assertThat(sseService.broadcastIfNewer(usd("1350.30", T0.plusSeconds(3)))).isTrue();
		// 통화가 다르면 따로 판단한다
		assertThat(sseService.broadcastIfNewer(
				new RateSnapshot(CurrencyCode.JPY, new BigDecimal("905.12"), T0, "TEST"))).isTrue();
	}

	@Test
	void Redis_최신_시세를_바꾼_틱만_매칭_이벤트로_알린다() {
		RateSnapshot newer = usd("1350.10", T0.plusSeconds(2));
		RateSnapshot older = usd("1350.00", T0.plusSeconds(1));
		given(cache.saveIfNewer(newer)).willReturn(true);
		given(cache.saveIfNewer(older)).willReturn(false);

		streamService.onTick(newer);
		streamService.onTick(older);

		verify(eventPublisher).publishEvent(new LatestRateUpdated(newer));
		verify(eventPublisher, never()).publishEvent(new LatestRateUpdated(older));
	}

	@Test
	void Redis_저장이_실패해도_SSE로는_보낸다() {
		given(cache.saveIfNewer(any())).willThrow(new RedisConnectionFailureException("down"));

		streamService.onTick(usd("1350.10", T0));

		assertThat(sseService.broadcastIfNewer(usd("1350.10", T0))).isFalse();
	}

	@Test
	void 잘못된_틱은_저장하지도_보내지도_않는다() {
		streamService.onTick(usd("0", T0));
		streamService.onTick(new RateSnapshot(CurrencyCode.KRW, BigDecimal.ONE, T0, "TEST"));
		streamService.onTick(new RateSnapshot(CurrencyCode.USD, new BigDecimal("1350"), null, "TEST"));

		verify(cache, never()).saveIfNewer(any());
		assertThat(sseService.broadcastIfNewer(usd("1350.10", T0))).isTrue();
	}

	@Test
	void 체결_기록_컬럼에_반올림_없이_들어가지_않는_기준율은_버린다() {
		streamService.onTick(usd("1350.123456789", T0));
		streamService.onTick(usd("100000000000", T0));
		verify(cache, never()).saveIfNewer(any());

		streamService.onTick(usd("1350.12345678", T0));
		verify(cache).saveIfNewer(any());
	}

	@Test
	void 관측_시각이_허용_오차보다_미래인_틱은_버린다() {
		Instant now = T0.plusSeconds(10);

		streamService.onTick(usd("1350.10", now.plus(RateStreamService.MAX_CLOCK_SKEW).plusMillis(1)));
		verify(cache, never()).saveIfNewer(any());

		streamService.onTick(usd("1350.20", now.plus(RateStreamService.MAX_CLOCK_SKEW)));
		verify(cache).saveIfNewer(any());
	}

	@Test
	void 구독하면_레지스트리에_등록된다() {
		sseService.subscribe();

		assertThat(sseService.subscriberCount()).isEqualTo(1);
	}

	private static RateSnapshot usd(String rate, Instant observedAt) {
		return new RateSnapshot(CurrencyCode.USD, new BigDecimal(rate), observedAt, "TEST");
	}
}
