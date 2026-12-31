package com.autolog.server.domain.rate.service;

import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.CurrencyCode;
import com.autolog.server.global.money.FxRoundingPolicy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

/**
 * 가상 시세 제너레이터. 통화마다 시작 시세에서 출발해 정규분포 변동으로 움직이고(random walk),
 * 시작 시세 ±maxDeviation 안에 머문다. 시세의 소수 자릿수는 시작 시세의 자릿수를 따르되 환율 컬럼 자릿수(8)를 넘지 않는다.
 *
 * <p>스프링 빈이 아니라 순수 객체라서 시드를 주면 테스트에서 같은 흐름을 재현할 수 있다.
 */
public class MockMarket {

	private final Map<CurrencyCode, BigDecimal> startRates;
	private final Map<CurrencyCode, BigDecimal> currentRates;
	private final BigDecimal volatility;
	private final BigDecimal maxDeviation;
	private final Random random;

	public MockMarket(Map<CurrencyCode, BigDecimal> startRates, BigDecimal volatility, BigDecimal maxDeviation, Long seed) {
		// new EnumMap<>(Map)은 빈 일반 Map을 받으면 예외를 던지므로 키 타입을 명시해 만든다
		this.startRates = new EnumMap<>(CurrencyCode.class);
		this.startRates.putAll(startRates);
		this.currentRates = new EnumMap<>(this.startRates);
		this.volatility = volatility;
		this.maxDeviation = maxDeviation;
		this.random = seed == null ? new Random() : new Random(seed);
	}

	/** 시세를 가진 통화들. KRW는 기준 통화라 제외한다. */
	public Iterable<CurrencyCode> currencies() {
		return currentRates.keySet().stream().filter(c -> c != CurrencyCode.KRW).toList();
	}

	/** 다음 틱의 기준율. 호출할 때마다 시세가 한 번 움직인다. */
	public synchronized BigDecimal next(CurrencyCode currency) {
		BigDecimal start = startRates.get(currency);
		if (start == null) {
			throw new BusinessException(ErrorCode.RATE_UNAVAILABLE, "Mock Market 시작 시세가 없는 통화: " + currency);
		}
		BigDecimal change = volatility.multiply(BigDecimal.valueOf(random.nextGaussian()));
		BigDecimal moved = currentRates.get(currency).multiply(BigDecimal.ONE.add(change));
		BigDecimal lower = start.multiply(BigDecimal.ONE.subtract(maxDeviation));
		BigDecimal upper = start.multiply(BigDecimal.ONE.add(maxDeviation));
		// 시작 시세가 끝에 0을 붙여 소수 8자리를 넘겨도(예: 1350.123456780) 틱은 환율 컬럼 자릿수를 넘지 않게 한다.
		// 넘으면 RateStreamService가 모든 틱을 버린다(#21).
		int scale = Math.min(start.scale(), FxRoundingPolicy.RATE_SCALE);
		BigDecimal next = moved.max(lower).min(upper).setScale(scale, RoundingMode.HALF_EVEN);
		currentRates.put(currency, next);
		return next;
	}
}
