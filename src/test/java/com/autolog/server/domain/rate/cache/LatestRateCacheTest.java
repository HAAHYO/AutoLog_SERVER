package com.autolog.server.domain.rate.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.money.CurrencyCode;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 저장된 시세 읽기 검증. 실제 Redis 왕복은 RateStreamingIntegrationTest(Testcontainers)가 확인한다. */
class LatestRateCacheTest {

	private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
	@SuppressWarnings("unchecked")
	private final HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
	private final LatestRateCache cache = new LatestRateCache(redisTemplate);

	@Test
	void 정상_시세는_그대로_읽는다() {
		stored("1350.12345678");

		Optional<RateSnapshot> found = cache.find(CurrencyCode.USD);

		assertThat(found).isPresent();
		assertThat(found.get().baseRate()).isEqualByComparingTo("1350.12345678");
	}

	@Test
	void 체결_기록_컬럼에_들어가지_않는_기준율은_없는_것으로_본다() {
		stored("1350.123456789");
		assertThat(cache.find(CurrencyCode.USD)).isEmpty();

		stored("100000000000");
		assertThat(cache.find(CurrencyCode.USD)).isEmpty();

		stored("0");
		assertThat(cache.find(CurrencyCode.USD)).isEmpty();
	}

	private void stored(String baseRate) {
		given(redisTemplate.<Object, Object>opsForHash()).willReturn(hashOps);
		given(hashOps.entries(RedisKeys.latestRate(CurrencyCode.USD))).willReturn(Map.of(
				"baseRate", baseRate,
				"observedAtMicros", "1764547200000000",
				"source", "TEST"));
	}
}
