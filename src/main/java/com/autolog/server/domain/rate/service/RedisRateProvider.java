package com.autolog.server.domain.rate.service;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Redis 최신 시세로 현재 시세를 돌려준다({@code fx.rate.provider=redis}, 기본).
 * 시세가 없거나, {@link FxRateProperties#maxAge()}보다 오래됐거나, Redis에 접속할 수 없으면 RATE_UNAVAILABLE(503)이다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "fx.rate", name = "provider", havingValue = "redis", matchIfMissing = true)
@RequiredArgsConstructor
public class RedisRateProvider implements CurrentRateProvider {

	private final LatestRateCache latestRateCache;
	private final FxRateProperties properties;
	private final Clock clock;

	@Override
	public RateQuote getQuote(CurrencyCode currency) {
		RateSnapshot snapshot = find(currency);
		Duration age = Duration.between(snapshot.observedAt(), Instant.now(clock));
		if (age.compareTo(properties.maxAge()) > 0) {
			throw new BusinessException(ErrorCode.RATE_UNAVAILABLE,
					"시세가 오래되어 사용할 수 없습니다: " + currency + ", " + age.toSeconds() + "초 전");
		}
		BigDecimal spreadRate = properties.spreadRates().get(currency);
		if (spreadRate == null) {
			throw new BusinessException(ErrorCode.RATE_UNAVAILABLE, "스프레드율이 설정되지 않았습니다: " + currency);
		}
		return new RateQuote(currency, snapshot.baseRate(), spreadRate, snapshot.observedAt(), snapshot.source());
	}

	private RateSnapshot find(CurrencyCode currency) {
		try {
			return latestRateCache.find(currency)
					.orElseThrow(() -> new BusinessException(ErrorCode.RATE_UNAVAILABLE, "수신한 시세가 없습니다: " + currency));
		} catch (DataAccessException e) {
			log.warn("Failed to read latest rate: {}", currency, e);
			throw new BusinessException(ErrorCode.RATE_UNAVAILABLE, "시세 저장소에 접속할 수 없습니다.");
		}
	}
}
