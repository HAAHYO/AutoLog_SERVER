package com.autolog.server.domain.order.service;

import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;

/**
 * 매칭 인덱스(ZSet)에 반영할 지정가 주문 변화. 트랜잭션 안에서 발행하고, 커밋된 뒤에만 반영한다
 * ({@link LimitOrderIndexSynchronizer}). 롤백된 주문이 인덱스에 남거나, 커밋 전에 매칭되는 일을 막는다.
 */
public sealed interface LimitOrderIndexEvent {

	IndexedOrder order();

	CurrencyCode currency();

	static IndexedOrder member(FxOrder order) {
		// LAZY 프록시의 id는 초기화 없이 읽힌다
		return new IndexedOrder(order.getId(), order.getAccount().getId());
	}

	/** 인덱스에 넣는다: 등록, 또는 꺼냈지만 지금은 체결 조건이 아니어서 되돌림 */
	record Indexed(IndexedOrder order, CurrencyCode currency, BigDecimal targetRate) implements LimitOrderIndexEvent {

		public static Indexed of(FxOrder order) {
			return new Indexed(member(order), order.getTargetCurrency(), order.getTargetRate());
		}
	}

	/** 인덱스에서 뺀다: 취소, 체결, 실패 */
	record Removed(IndexedOrder order, CurrencyCode currency) implements LimitOrderIndexEvent {

		public static Removed of(FxOrder order) {
			return new Removed(member(order), order.getTargetCurrency());
		}
	}
}
