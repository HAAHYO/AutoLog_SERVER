package com.autolog.server.domain.order.facade;

import com.autolog.server.domain.account.service.AccountService;
import com.autolog.server.domain.idempotency.service.IdempotencyService;
import com.autolog.server.domain.order.dto.request.MarketBuyRequest;
import com.autolog.server.domain.order.dto.response.MarketOrderResponse;
import com.autolog.server.domain.order.service.MarketOrderService;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.lock.AccountLock;
import com.autolog.server.global.money.CurrencyCode;
import java.util.EnumSet;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 트랜잭션 밖에서 KRW·외화 계좌를 준비(없으면 개설)한 뒤, KRW 계좌 락을 잡고 매수 트랜잭션을 실행한다.
 * 같은 계좌의 지정가 체결과 동시에 실행되지 않는다. 락은 트랜잭션이 커밋된 뒤에 풀린다({@link AccountLock}).
 */
@Component
@RequiredArgsConstructor
public class MarketOrderFacade {

	private final AccountService accountService;
	private final MarketOrderService marketOrderService;
	private final IdempotencyService idempotencyService;
	private final AccountLock accountLock;

	public MarketOrderResponse buy(Long userId, String idemKey, MarketBuyRequest request) {
		if (request.targetCurrency() == CurrencyCode.KRW) {
			throw new BusinessException(ErrorCode.ORDER_CURRENCY_NOT_SUPPORTED, "KRW로 KRW를 살 수 없습니다.");
		}
		idempotencyService.validateKey(idemKey);
		Map<CurrencyCode, Long> accountIds = accountService.getOrOpenUserAccountIds(userId,
				EnumSet.of(CurrencyCode.KRW, request.targetCurrency()));
		Long krwAccountId = accountIds.get(CurrencyCode.KRW);
		return accountLock.executeWithLock(krwAccountId, () -> marketOrderService.buy(userId, krwAccountId,
				accountIds.get(request.targetCurrency()), idemKey, request));
	}
}
