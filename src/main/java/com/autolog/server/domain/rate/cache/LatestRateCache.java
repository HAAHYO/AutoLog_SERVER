package com.autolog.server.domain.rate.cache;

import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.money.CurrencyCode;
import com.autolog.server.global.money.FxRoundingPolicy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis 최신 시세 {@code fx:rate:{CUR}} (Hash: baseRate, observedAtMicros, source).
 *
 * <p>틱은 늦게 도착할 수 있으므로, 저장된 관측 시각보다 과거이거나 같은 틱은 덮어쓰지 않는다.
 * 비교와 쓰기가 원자적이어야 해서 Lua 스크립트로 한다. 관측 시각은 Lua 숫자(double)로 정확히 비교할 수 있도록
 * 에포크 마이크로초로 저장한다(2^53 미만).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LatestRateCache {

	private static final String BASE_RATE = "baseRate";
	private static final String OBSERVED_AT_MICROS = "observedAtMicros";
	private static final String SOURCE = "source";

	private static final RedisScript<Long> SAVE_IF_NEWER = RedisScript.of("""
			local current = redis.call('HGET', KEYS[1], 'observedAtMicros')
			if current and tonumber(current) >= tonumber(ARGV[2]) then
				return 0
			end
			redis.call('HSET', KEYS[1], 'baseRate', ARGV[1], 'observedAtMicros', ARGV[2], 'source', ARGV[3])
			return 1
			""", Long.class);

	private final StringRedisTemplate redisTemplate;

	/** @return 저장했으면 true, 저장된 값이 더 최신이거나 같아서 버렸으면 false */
	public boolean saveIfNewer(RateSnapshot snapshot) {
		Long saved = redisTemplate.execute(SAVE_IF_NEWER, List.of(RedisKeys.latestRate(snapshot.currency())),
				snapshot.baseRate().toPlainString(), String.valueOf(toMicros(snapshot.observedAt())), snapshot.source());
		return saved != null && saved == 1L;
	}

	/** @return 저장된 시세. 없거나 필드가 빠졌거나 형식·범위가 틀리면(수동 수정, 옛 형식) 없는 것으로 본다 */
	public Optional<RateSnapshot> find(CurrencyCode currency) {
		Map<Object, Object> hash = redisTemplate.opsForHash().entries(RedisKeys.latestRate(currency));
		if (hash.isEmpty()) {
			return Optional.empty();
		}
		Object baseRate = hash.get(BASE_RATE);
		Object observedAtMicros = hash.get(OBSERVED_AT_MICROS);
		Object source = hash.get(SOURCE);
		if (baseRate == null || observedAtMicros == null || source == null) {
			log.warn("Ignored incomplete latest rate: {} - {}", currency, hash.keySet());
			return Optional.empty();
		}
		try {
			BigDecimal rate = new BigDecimal((String) baseRate);
			if (rate.signum() <= 0 || !FxRoundingPolicy.fitsRateColumn(rate)) {
				// 체결 기록(fx_orders.base_rate)에 반올림 없이 남길 수 없는 값. 틱 수신 검증과 같은 기준이다(#21)
				log.warn("Ignored out-of-range latest rate: {} - {}", currency, baseRate);
				return Optional.empty();
			}
			return Optional.of(new RateSnapshot(
					currency,
					rate,
					Instant.EPOCH.plus(Long.parseLong((String) observedAtMicros), ChronoUnit.MICROS),
					(String) source));
		} catch (NumberFormatException e) {
			log.warn("Ignored malformed latest rate: {} - {}", currency, e.getMessage());
			return Optional.empty();
		}
	}

	private static long toMicros(Instant instant) {
		return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
	}
}
