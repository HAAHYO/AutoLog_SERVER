package com.autolog.server.domain.order.dto.request;

import com.autolog.server.global.money.CurrencyCode;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * 지정가 매수: 적용환율이 {@code targetRate} 이하가 되면 KRW {@code krwAmount}만큼 {@code targetCurrency}를 산다(Q12).
 * 목표환율은 시세와 같은 고시 단위당 원화다(JPY는 100엔당). 등록할 때 KRW를 묶지 않는다(Q6).
 */
public record LimitBuyRequest(
		@NotNull CurrencyCode targetCurrency,
		@NotNull @Positive @Digits(integer = 15, fraction = 0) BigDecimal krwAmount,
		// fx_orders.target_rate DECIMAL(19,8)에 반올림 없이 들어가는 값만 받는다
		@NotNull @Positive @Digits(integer = 11, fraction = 8) BigDecimal targetRate
) {

	/** 같은 값을 다른 표기(1000, 1000.00)로 보내도 멱등성 해시가 같도록 정규화한다. */
	public LimitBuyRequest {
		krwAmount = krwAmount == null ? null : krwAmount.stripTrailingZeros();
		targetRate = targetRate == null ? null : targetRate.stripTrailingZeros();
	}
}
