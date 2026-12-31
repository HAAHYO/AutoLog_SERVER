package com.autolog.server.domain.order.dto.response;

import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.entity.OrderType;
import com.autolog.server.global.money.CurrencyCode;
import com.autolog.server.global.money.FxRoundingPolicy;
import com.autolog.server.global.money.FxSide;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * 주문 조회 응답 (시장가·지정가 공통). 금액·환율은 JSON 문자열로 나간다.
 *
 * <ul>
 *   <li>targetRate: 시장가는 null. 소수 8자리로 고정</li>
 *   <li>foreignAmount, baseRate, appliedRate, spreadRate, preferentialRate, rateSource, rateObservedAt, executedAt:
 *       COMPLETED가 아니면 null</li>
 *   <li>failureReason: FAILED가 아니면 null</li>
 *   <li>closedAt: PENDING이면 null</li>
 * </ul>
 */
public record OrderResponse(
		Long orderId,
		OrderType orderType,
		FxSide side,
		OrderStatus status,
		CurrencyCode targetCurrency,
		BigDecimal targetRate,
		BigDecimal krwAmount,
		BigDecimal foreignAmount,
		BigDecimal baseRate,
		BigDecimal appliedRate,
		BigDecimal spreadRate,
		BigDecimal preferentialRate,
		String rateSource,
		Instant rateObservedAt,
		String failureReason,
		Instant createdAt,
		Instant executedAt,
		Instant closedAt
) {

	public static OrderResponse from(FxOrder order) {
		CurrencyCode currency = order.getTargetCurrency();
		BigDecimal foreignAmount = order.getForeignAmount();
		BigDecimal targetRate = order.getTargetRate();
		return new OrderResponse(
				order.getId(),
				order.getOrderType(),
				order.getSide(),
				order.getStatus(),
				currency,
				// 등록 직후(요청 값)와 DB에서 읽은 뒤(scale 8)의 표기가 같도록 고정한다. 요청이 소수 8자리 이내라 반올림은 없다
				targetRate == null ? null : targetRate.setScale(FxRoundingPolicy.RATE_SCALE),
				CurrencyCode.KRW.toScale(order.getKrwAmount()),
				foreignAmount == null ? null : currency.toScale(foreignAmount),
				order.getBaseRate(),
				order.getAppliedRate(),
				order.getSpreadRate(),
				order.getPreferentialRate(),
				order.getRateSource(),
				order.getRateObservedAt(),
				order.getFailureReason(),
				order.getCreatedAt(),
				order.getExecutedAt(),
				order.getClosedAt());
	}
}
