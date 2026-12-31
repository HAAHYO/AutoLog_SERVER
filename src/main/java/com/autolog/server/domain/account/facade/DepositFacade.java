package com.autolog.server.domain.account.facade;

import com.autolog.server.domain.account.dto.request.DepositRequest;
import com.autolog.server.domain.account.dto.response.DepositResponse;
import com.autolog.server.domain.account.service.AccountService;
import com.autolog.server.domain.account.service.DepositService;
import com.autolog.server.domain.idempotency.service.IdempotencyService;
import com.autolog.server.global.lock.AccountLock;
import com.autolog.server.global.money.CurrencyCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 트랜잭션 밖에서 계좌를 준비(없으면 개설)한 뒤, KRW 계좌 락을 잡고 충전 트랜잭션을 실행한다.
 * 입금은 잔액을 음수로 만들지 않지만, 같은 계좌의 매수·체결과 동시에 실행되면 {@code @Version} 충돌(409)이 나므로 순서대로 처리한다.
 */
@Component
@RequiredArgsConstructor
public class DepositFacade {

	private final AccountService accountService;
	private final DepositService depositService;
	private final IdempotencyService idempotencyService;
	private final AccountLock accountLock;

	public DepositResponse deposit(Long userId, String idemKey, DepositRequest request) {
		idempotencyService.validateKey(idemKey);
		Long krwAccountId = accountService.getOrOpenUserAccountId(userId, CurrencyCode.KRW);
		return accountLock.executeWithLock(krwAccountId,
				() -> depositService.deposit(userId, krwAccountId, idemKey, request));
	}
}
