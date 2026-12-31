package com.autolog.server.domain.order.messaging;

import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * fx-order-matched 메시지: 지정가 주문이 시세 틱에서 매칭되었으니 체결하라는 요청. 키는 {@code accountId}.
 * 기준율은 문자열로 직렬화된다(앱의 JsonMapper). 체결은 이 기준율이 아니라 체결 시점의 최신 시세로 다시 판정한다.
 *
 * @param eventId         매칭마다 새로 만드는 id (추적용. 중복 체결은 주문 상태로 막는다)
 * @param accountId       출금 계좌 id (계좌 락 키, 파티션 키)
 * @param matchedBaseRate 매칭한 틱의 기준율 (기록용)
 */
public record OrderMatchedMessage(UUID eventId, Long orderId, Long accountId, CurrencyCode currency,
		BigDecimal matchedBaseRate, Instant rateObservedAt, Instant matchedAt) {
}
