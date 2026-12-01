package com.autolog.server.domain.rate.messaging;

import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * fx-rate-topic 메시지. 앱의 JsonMapper로 직렬화하므로 기준율은 REST와 같이 문자열로 나간다.
 *
 * @param eventId    틱마다 새로 만드는 id (추적용)
 * @param observedAt 시세 관측 시각. 순서 판단 기준
 */
public record RateTickMessage(UUID eventId, CurrencyCode currency, BigDecimal baseRate, Instant observedAt, String source) {

	public static RateTickMessage of(RateSnapshot snapshot) {
		return new RateTickMessage(UUID.randomUUID(), snapshot.currency(), snapshot.baseRate(), snapshot.observedAt(),
				snapshot.source());
	}

	public RateSnapshot toSnapshot() {
		return new RateSnapshot(currency, baseRate, observedAt, source);
	}
}
