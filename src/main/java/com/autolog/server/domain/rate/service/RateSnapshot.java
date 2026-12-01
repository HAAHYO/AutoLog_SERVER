package com.autolog.server.domain.rate.service;

import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * 한 통화의 시세 관측값. 기준율은 {@link CurrencyCode#getRateUnit()} 단위당 원화다.
 * 스프레드율은 시세가 아니라 회사 정책이라 담지 않는다({@link FxRateProperties#spreadRates()}).
 */
public record RateSnapshot(CurrencyCode currency, BigDecimal baseRate, Instant observedAt, String source) {

	/** 같은 통화에서 이 관측값이 {@code other}보다 나중인지. 같은 시각이면 중복 틱으로 본다. */
	public boolean isNewerThan(RateSnapshot other) {
		return other == null || observedAt.isAfter(other.observedAt());
	}
}
