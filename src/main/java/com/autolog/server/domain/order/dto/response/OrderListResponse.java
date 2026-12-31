package com.autolog.server.domain.order.dto.response;

import java.util.List;

/**
 * 내 주문 목록 (최신순, cursor 페이지네이션).
 *
 * @param nextCursor 다음 페이지 요청에 {@code cursor}로 넘길 값. 마지막 페이지면 null
 */
public record OrderListResponse(List<OrderResponse> orders, Long nextCursor) {
}
