package com.autolog.server.domain.rate.dto.response;

import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;

/** 시세 SSE 이벤트 데이터. 기준율은 통화의 고시 단위당 원화(JPY는 100엔당)이고 문자열로 나간다. */
public record RateResponse(CurrencyCode currency, BigDecimal baseRate, Instant observedAt, String source) {

	public static RateResponse from(RateSnapshot snapshot) {
		return new RateResponse(snapshot.currency(), snapshot.baseRate(), snapshot.observedAt(), snapshot.source());
	}
}
