package com.autolog.server.domain.rate.service;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Mock Market 설정(fx.mock-market.*). 시작 시세는 {@link FxRateProperties#baseRates()}다.
 *
 * @param enabled      켜면 interval마다 모든 통화의 틱을 fx-rate-topic으로 발행한다
 * @param interval     틱 주기
 * @param seed         난수 시드. 고정하면 같은 시세 흐름이 재현된다. null이면 매번 다르다
 * @param volatility   틱당 변동률의 표준편차 (예: 0.0005 = 0.05%)
 * @param maxDeviation 시작 시세에서 벗어날 수 있는 최대 비율 (예: 0.05 = ±5%)
 */
@ConfigurationProperties(prefix = "fx.mock-market")
public record MockMarketProperties(
		boolean enabled,
		Duration interval,
		Long seed,
		BigDecimal volatility,
		BigDecimal maxDeviation
) {

	public MockMarketProperties {
		interval = interval == null ? Duration.ofSeconds(1) : interval;
		volatility = volatility == null ? new BigDecimal("0.0005") : volatility;
		maxDeviation = maxDeviation == null ? new BigDecimal("0.05") : maxDeviation;
	}
}
