package com.autolog.server.domain.rate.service;

import com.autolog.server.global.money.CurrencyCode;

/**
 * 현재 시세 조회. {@code fx.rate.provider}로 구현을 고른다:
 * {@link RedisRateProvider}(기본, 스트리밍된 최신 시세) 또는 {@link ConfiguredRateProvider}(고정 시세).
 */
public interface CurrentRateProvider {

	/** @throws com.autolog.server.global.exception.BusinessException 시세가 없으면 RATE_UNAVAILABLE */
	RateQuote getQuote(CurrencyCode currency);
}
