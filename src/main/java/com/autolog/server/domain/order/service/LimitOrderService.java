package com.autolog.server.domain.order.service;

import com.autolog.server.domain.account.entity.Account;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.domain.idempotency.service.IdempotencyService;
import com.autolog.server.domain.order.dto.request.LimitBuyRequest;
import com.autolog.server.domain.order.dto.response.OrderListResponse;
import com.autolog.server.domain.order.dto.response.OrderResponse;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 지정가 주문 등록·조회·취소. 체결은 {@link LimitOrderExecutionService}. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LimitOrderService {

	public static final int DEFAULT_PAGE_SIZE = 20;
	public static final int MAX_PAGE_SIZE = 100;

	private final IdempotencyService idempotencyService;
	private final FxOrderRepository fxOrderRepository;
	private final AccountRepository accountRepository;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	/** 등록. 커밋된 뒤에 매칭 인덱스에 넣는다(롤백된 주문이 매칭되지 않게). KRW는 묶지 않는다(Q6). */
	@Transactional
	public OrderResponse register(Long userId, Long krwAccountId, String idemKey, LimitBuyRequest request) {
		return idempotencyService.execute(userId, idemKey, request, OrderResponse.class, () -> {
			Account krwAccount = accountRepository.getReferenceById(krwAccountId);
			FxOrder order = fxOrderRepository.saveAndFlush(FxOrder.limitBuy(userId, krwAccount, request.targetCurrency(),
					request.targetRate(), request.krwAmount()));
			eventPublisher.publishEvent(
					new LimitOrderIndexEvent.Indexed(order.getId(), order.getTargetCurrency(), order.getTargetRate()));
			return OrderResponse.from(order);
		});
	}

	/**
	 * 취소. 같은 계좌의 체결과 겹치지 않도록 계좌 락 안에서 불러야 한다({@code LimitOrderFacade}).
	 * 이미 종결된 주문이면 409(ORDER_NOT_PENDING).
	 */
	@Transactional
	public OrderResponse cancel(Long userId, Long orderId) {
		FxOrder order = getOwnedOrder(userId, orderId);
		order.cancel(Instant.now(clock));
		eventPublisher.publishEvent(new LimitOrderIndexEvent.Removed(order.getId(), order.getTargetCurrency()));
		return OrderResponse.from(order);
	}

	public OrderResponse getOrder(Long userId, Long orderId) {
		return OrderResponse.from(getOwnedOrder(userId, orderId));
	}

	/** 최신순. {@code cursor}가 있으면 그 id보다 오래된 주문부터. */
	public OrderListResponse getOrders(Long userId, Long cursor, Integer size) {
		int pageSize = size == null ? DEFAULT_PAGE_SIZE : size;
		if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
			throw new BusinessException(ErrorCode.INVALID_INPUT, "size는 1 이상 " + MAX_PAGE_SIZE + " 이하여야 합니다.");
		}
		// 다음 페이지가 있는지 알기 위해 하나 더 읽는다
		Limit limit = Limit.of(pageSize + 1);
		List<FxOrder> found = cursor == null
				? fxOrderRepository.findAllByUserIdOrderByIdDesc(userId, limit)
				: fxOrderRepository.findAllByUserIdAndIdLessThanOrderByIdDesc(userId, cursor, limit);
		boolean hasNext = found.size() > pageSize;
		List<FxOrder> page = hasNext ? found.subList(0, pageSize) : found;
		return new OrderListResponse(page.stream().map(OrderResponse::from).toList(),
				hasNext ? page.get(page.size() - 1).getId() : null);
	}

	/** 계좌 락을 잡을 출금 계좌 id. 다른 사용자의 주문이면 404 */
	public Long getDebitAccountId(Long userId, Long orderId) {
		// LAZY 프록시의 id는 초기화 없이 읽힌다
		return getOwnedOrder(userId, orderId).getAccount().getId();
	}

	/** 다른 사용자의 주문은 없는 것과 같게 404로 응답한다(존재 여부를 드러내지 않음). */
	private FxOrder getOwnedOrder(Long userId, Long orderId) {
		return fxOrderRepository.findByIdAndUserId(orderId, userId)
				.orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
	}
}
