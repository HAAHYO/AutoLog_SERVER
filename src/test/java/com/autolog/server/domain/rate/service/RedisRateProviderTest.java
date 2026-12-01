package com.autolog.server.domain.rate.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

class RedisRateProviderTest {

	private static final Instant NOW = Instant.parse("2026-12-01T00:00:10Z");

	private final LatestRateCache cache = mock(LatestRateCache.class);
	private final FxRateProperties properties = new FxRateProperties(
			Map.of(), Map.of(CurrencyCode.USD, new BigDecimal("0.0175")), null, Duration.ofSeconds(10));
	private final RedisRateProvider provider = new RedisRateProvider(cache, properties, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void 최신_시세에_설정된_스프레드율을_붙여_돌려준다() {
		given(cache.find(CurrencyCode.USD)).willReturn(Optional.of(snapshot(NOW.minusSeconds(1))));

		RateQuote quote = provider.getQuote(CurrencyCode.USD);

		assertThat(quote.baseRate()).isEqualByComparingTo("1351.25");
		assertThat(quote.spreadRate()).isEqualByComparingTo("0.0175");
		assertThat(quote.observedAt()).isEqualTo(NOW.minusSeconds(1));
		assertThat(quote.source()).isEqualTo("MOCK_MARKET");
	}

	@Test
	void 정확히_최대_나이인_시세는_쓸_수_있다() {
		given(cache.find(CurrencyCode.USD)).willReturn(Optional.of(snapshot(NOW.minusSeconds(10))));

		assertThat(provider.getQuote(CurrencyCode.USD).baseRate()).isEqualByComparingTo("1351.25");
	}

	@Test
	void 최대_나이를_넘은_시세는_503이다() {
		given(cache.find(CurrencyCode.USD)).willReturn(Optional.of(snapshot(NOW.minusSeconds(10).minusMillis(1))));

		assertRateUnavailable();
	}

	@Test
	void 시세가_없으면_503이다() {
		given(cache.find(CurrencyCode.USD)).willReturn(Optional.empty());

		assertRateUnavailable();
	}

	@Test
	void Redis에_접속할_수_없으면_500이_아니라_503이다() {
		given(cache.find(CurrencyCode.USD)).willThrow(new RedisConnectionFailureException("down"));

		assertRateUnavailable();
	}

	@Test
	void 스프레드율이_설정되지_않은_통화는_503이다() {
		given(cache.find(CurrencyCode.EUR)).willReturn(Optional.of(
				new RateSnapshot(CurrencyCode.EUR, new BigDecimal("1480.00"), NOW, "MOCK_MARKET")));

		assertThatThrownBy(() -> provider.getQuote(CurrencyCode.EUR))
				.isInstanceOf(BusinessException.class)
				.extracting("errorCode")
				.isEqualTo(ErrorCode.RATE_UNAVAILABLE);
	}

	private void assertRateUnavailable() {
		assertThatThrownBy(() -> provider.getQuote(CurrencyCode.USD))
				.isInstanceOf(BusinessException.class)
				.extracting("errorCode")
				.isEqualTo(ErrorCode.RATE_UNAVAILABLE);
	}

	private static RateSnapshot snapshot(Instant observedAt) {
		return new RateSnapshot(CurrencyCode.USD, new BigDecimal("1351.25"), observedAt, "MOCK_MARKET");
	}
}
