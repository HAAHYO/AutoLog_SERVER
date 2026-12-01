package com.autolog.server.domain.account.dto.response;

import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;

public record DepositResponse(String txGroupId, CurrencyCode currency, BigDecimal amount, BigDecimal balance) {

	public static DepositResponse of(String txGroupId, CurrencyCode currency, BigDecimal amount, BigDecimal balance) {
		return new DepositResponse(txGroupId, currency, currency.toScale(amount), currency.toScale(balance));
	}
}
