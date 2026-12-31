package com.autolog.server.domain.rate.service;

import com.autolog.server.global.money.CurrencyCode;
import com.autolog.server.global.money.FxRoundingPolicy;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 시세 설정(fx.rate.*).
 *
 * <p>시세 출처는 {@code fx.rate.provider}로 고른다. {@code redis}(기본)는 스트리밍된 최신 시세,
 * {@code configured}는 아래 고정 시세를 쓴다(테스트, Docker 없는 로컬).
 *
 * @param baseRates                통화별 매매기준율 (rateUnit 단위당 원화). 고정 시세이자 Mock Market의 출발점
 * @param spreadRates              통화별 스프레드율 (예: 0.0175 = 1.75%)
 * @param defaultPreferentialRate  고객 등급이 없을 때 쓰는 우대율 (등급 저장 위치는 Q8 인증 때 결정)
 * @param maxAge                   체결에 쓸 수 있는 시세의 최대 나이 (PRODUCT Q11, 2026-12-01 결정: 10초)
 */
@ConfigurationProperties(prefix = "fx.rate")
public record FxRateProperties(
		Map<CurrencyCode, BigDecimal> baseRates,
		Map<CurrencyCode, BigDecimal> spreadRates,
		BigDecimal defaultPreferentialRate,
		Duration maxAge
) {

	/**
	 * 값이 체결 기록 컬럼(fx_orders.base_rate, spread_rate, preferential_rate)에 반올림 없이 들어가는지 확인한다(#21).
	 * 설정 오류이므로 요청 시점이 아니라 앱 시작 시점에 실패시킨다(바인딩 실패로 컨텍스트가 뜨지 않음).
	 */
	public FxRateProperties {
		baseRates = baseRates == null ? Map.of() : Map.copyOf(baseRates);
		spreadRates = spreadRates == null ? Map.of() : Map.copyOf(spreadRates);
		defaultPreferentialRate = defaultPreferentialRate == null ? BigDecimal.ZERO : defaultPreferentialRate;
		maxAge = maxAge == null ? Duration.ofSeconds(10) : maxAge;

		baseRates.forEach((currency, rate) -> require(rate.signum() > 0 && FxRoundingPolicy.fitsRateColumn(rate),
				"fx.rate.base-rates." + currency + "는 0보다 크고 DECIMAL(19,8)에 들어가야 합니다: " + rate));
		spreadRates.forEach((currency, rate) -> require(
				rate.signum() >= 0 && rate.compareTo(BigDecimal.ONE) < 0 && FxRoundingPolicy.fitsRatioColumn(rate),
				"fx.rate.spread-rates." + currency + "는 0 이상 1 미만, 소수 6자리 이내여야 합니다: " + rate));
		require(defaultPreferentialRate.signum() >= 0 && defaultPreferentialRate.compareTo(BigDecimal.ONE) <= 0
						&& FxRoundingPolicy.fitsRatioColumn(defaultPreferentialRate),
				"fx.rate.default-preferential-rate는 0 이상 1 이하, 소수 6자리 이내여야 합니다: " + defaultPreferentialRate);
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalArgumentException(message);
		}
	}
}
