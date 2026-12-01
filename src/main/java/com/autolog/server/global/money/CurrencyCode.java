package com.autolog.server.global.money;

import java.math.BigDecimal;
import lombok.Getter;

/**
 * 지원 통화 (ISO 4217).
 *
 * <p>{@code scale}은 고객에게 지급·차감되는 최종 금액의 소수 자릿수이고,
 * {@code rateUnit}은 환율 고시 기준 단위다. JPY는 국내 관례대로 100엔당 원화로 고시한다.
 */
@Getter
public enum CurrencyCode {

	KRW(0, 1),
	USD(2, 1),
	JPY(0, 100),
	EUR(2, 1);

	private final int scale;
	private final BigDecimal rateUnit;

	CurrencyCode(int scale, int rateUnit) {
		this.scale = scale;
		this.rateUnit = BigDecimal.valueOf(rateUnit);
	}

	/** 금액의 소수 자릿수가 이 통화의 최종 금액 자릿수를 넘지 않는지 확인한다. */
	public boolean fitsScale(BigDecimal amount) {
		return amount.stripTrailingZeros().scale() <= scale;
	}

	/**
	 * 이미 이 통화 자릿수에 맞는 금액(DB scale 4)을 응답용 자릿수로 맞춘다. 반올림하지 않는다.
	 *
	 * @throws ArithmeticException 버려야 할 0이 아닌 자릿수가 있으면 (계산 버그)
	 */
	public BigDecimal toScale(BigDecimal amount) {
		return amount.setScale(scale);
	}
}
