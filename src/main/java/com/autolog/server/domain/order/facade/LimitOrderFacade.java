package com.autolog.server.domain.order.facade;

import com.autolog.server.domain.account.service.AccountService;
import com.autolog.server.domain.idempotency.service.IdempotencyService;
import com.autolog.server.domain.order.dto.request.LimitBuyRequest;
import com.autolog.server.domain.order.dto.response.OrderResponse;
import com.autolog.server.domain.order.service.LimitOrderService;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.lock.AccountLock;
import com.autolog.server.global.money.CurrencyCode;
import java.util.EnumSet;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 지정가 주문 등록·취소의 트랜잭션 밖 준비(계좌 개설, 계좌 락). */
@Component
@RequiredArgsConstructor
public class LimitOrderFacade {

	private final AccountService accountService;
	private final IdempotencyService idempotencyService;
	private final LimitOrderService limitOrderService;
	private final AccountLock accountLock;

	/**
	 * 체결은 요청 밖(Kafka 컨슈머)에서 일어나므로, 입금받을 외화 계좌까지 등록할 때 미리 만든다.
	 * 잔액을 바꾸지 않으므로 계좌 락은 잡지 않는다.
	 */
	public OrderResponse register(Long userId, String idemKey, LimitBuyRequest request) {
		if (request.targetCurrency() == CurrencyCode.KRW) {
			throw new BusinessException(ErrorCode.ORDER_CURRENCY_NOT_SUPPORTED, "KRW로 KRW를 살 수 없습니다.");
		}
		idempotencyService.validateKey(idemKey);
		Map<CurrencyCode, Long> accountIds = accountService.getOrOpenUserAccountIds(userId,
				EnumSet.of(CurrencyCode.KRW, request.targetCurrency()));
		return limitOrderService.register(userId, accountIds.get(CurrencyCode.KRW), idemKey, request);
	}

	/** 같은 주문의 체결과 동시에 실행되지 않도록 출금 계좌 락 안에서 취소한다. 둘 중 먼저 커밋한 쪽만 성공한다. */
	public OrderResponse cancel(Long userId, Long orderId) {
		Long debitAccountId = limitOrderService.getDebitAccountId(userId, orderId);
		return accountLock.executeWithLock(debitAccountId, () -> limitOrderService.cancel(userId, orderId));
	}
}
