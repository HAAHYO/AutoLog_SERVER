package com.autolog.server.domain.order.controller;

import com.autolog.server.domain.order.dto.request.LimitBuyRequest;
import com.autolog.server.domain.order.dto.request.MarketBuyRequest;
import com.autolog.server.domain.order.dto.response.MarketOrderResponse;
import com.autolog.server.domain.order.dto.response.OrderListResponse;
import com.autolog.server.domain.order.dto.response.OrderResponse;
import com.autolog.server.domain.order.facade.LimitOrderFacade;
import com.autolog.server.domain.order.facade.MarketOrderFacade;
import com.autolog.server.domain.order.service.LimitOrderService;
import com.autolog.server.global.web.CurrentUserId;
import com.autolog.server.global.web.RequestHeaders;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

	private final MarketOrderFacade marketOrderFacade;
	private final LimitOrderFacade limitOrderFacade;
	private final LimitOrderService limitOrderService;

	/** 시장가 매수 (즉시 환전, KRW → 외화). */
	@PostMapping("/market")
	public ResponseEntity<MarketOrderResponse> marketBuy(@CurrentUserId Long userId,
			@RequestHeader(RequestHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
			@Valid @RequestBody MarketBuyRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(marketOrderFacade.buy(userId, idempotencyKey, request));
	}

	/** 지정가 매수 등록. 적용환율이 목표환율 이하가 되면 자동으로 체결된다. */
	@PostMapping("/limit")
	public ResponseEntity<OrderResponse> limitBuy(@CurrentUserId Long userId,
			@RequestHeader(RequestHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
			@Valid @RequestBody LimitBuyRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(limitOrderFacade.register(userId, idempotencyKey, request));
	}

	/** 내 주문 목록 (최신순, cursor 페이지네이션). */
	@GetMapping
	public ResponseEntity<OrderListResponse> getOrders(@CurrentUserId Long userId,
			@RequestParam(required = false) Long cursor, @RequestParam(required = false) Integer size) {
		return ResponseEntity.ok(limitOrderService.getOrders(userId, cursor, size));
	}

	@GetMapping("/{orderId}")
	public ResponseEntity<OrderResponse> getOrder(@CurrentUserId Long userId, @PathVariable Long orderId) {
		return ResponseEntity.ok(limitOrderService.getOrder(userId, orderId));
	}

	/** 지정가 주문 취소 (Q5). PENDING이 아니면 409. */
	@PostMapping("/{orderId}/cancel")
	public ResponseEntity<OrderResponse> cancel(@CurrentUserId Long userId, @PathVariable Long orderId) {
		return ResponseEntity.ok(limitOrderService.cancel(userId, orderId));
	}
}
