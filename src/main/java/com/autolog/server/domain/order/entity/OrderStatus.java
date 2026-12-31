package com.autolog.server.domain.order.entity;

/**
 * 주문 상태. PENDING 외에는 모두 종결 상태라 더 이상 바뀌지 않는다. 만료(EXPIRED, Q5)는 아직 없다.
 *
 * <p>MySQL에서는 이 컬럼이 네이티브 enum으로 만들어지고 {@code ddl-auto: update}가 상수 추가를 반영하지 않는다.
 * 상수를 추가하면 {@code ALTER TABLE fx_orders MODIFY status enum(...) NOT NULL}을 수동으로 실행한다.
 */
public enum OrderStatus {
	PENDING,
	COMPLETED,
	FAILED,
	/** 사용자가 취소한 지정가 주문 (Q5) */
	CANCELLED;

	public boolean isTerminal() {
		return this != PENDING;
	}
}
