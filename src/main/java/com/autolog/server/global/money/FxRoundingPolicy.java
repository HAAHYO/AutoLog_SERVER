package com.autolog.server.global.money;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 반올림 정책. 단수 차이가 항상 회사(스프레드 수익 계정) 쪽에 남도록 한다.
 *
 * <ul>
 *   <li>적용환율: 고객이 살 때 올림, 팔 때 내림 (scale 8)</li>
 *   <li>고객이 받는 금액: 내림</li>
 *   <li>고객이 내는 금액: 올림</li>
 * </ul>
 */
public final class FxRoundingPolicy {

	public static final int RATE_SCALE = 8;
	public static final int RATIO_SCALE = 6;
	/** 환율 컬럼 DECIMAL(19,8)의 정수부 자릿수 */
	private static final int RATE_INTEGER_DIGITS = 19 - RATE_SCALE;
	/** 스프레드율·우대율 컬럼 DECIMAL(7,6)의 정수부 자릿수 */
	private static final int RATIO_INTEGER_DIGITS = 7 - RATIO_SCALE;

	private FxRoundingPolicy() {
	}

	/**
	 * 환율(기준율, 적용환율)이 DECIMAL(19,8) 컬럼에 반올림 없이 들어가는지.
	 * 넘치면 MySQL이 소수부를 조용히 반올림하거나(체결 재현 불가) 정수부 초과로 INSERT가 실패한다(#21).
	 */
	public static boolean fitsRateColumn(BigDecimal rate) {
		return fits(rate, RATE_INTEGER_DIGITS, RATE_SCALE);
	}

	/** 스프레드율·우대율이 DECIMAL(7,6) 컬럼에 반올림 없이 들어가는지. */
	public static boolean fitsRatioColumn(BigDecimal ratio) {
		return fits(ratio, RATIO_INTEGER_DIGITS, RATIO_SCALE);
	}

	private static boolean fits(BigDecimal value, int integerDigits, int scale) {
		BigDecimal stripped = value.stripTrailingZeros();
		return stripped.scale() <= scale && stripped.precision() - stripped.scale() <= integerDigits;
	}

	public static BigDecimal roundRate(BigDecimal rate, FxSide side) {
		RoundingMode mode = side == FxSide.BUY ? RoundingMode.UP : RoundingMode.DOWN;
		return rate.setScale(RATE_SCALE, mode);
	}

	public static BigDecimal roundPayout(BigDecimal amount, CurrencyCode currency) {
		return amount.setScale(currency.getScale(), RoundingMode.DOWN);
	}

	public static BigDecimal roundCharge(BigDecimal amount, CurrencyCode currency) {
		return amount.setScale(currency.getScale(), RoundingMode.UP);
	}
}
