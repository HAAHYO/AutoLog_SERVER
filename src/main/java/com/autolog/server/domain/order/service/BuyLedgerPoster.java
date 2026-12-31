package com.autolog.server.domain.order.service;

import com.autolog.server.domain.account.entity.AccountType;
import com.autolog.server.domain.account.service.SystemAccountService;
import com.autolog.server.domain.ledger.service.LedgerService;
import com.autolog.server.domain.ledger.service.TxGroup;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 매수(KRW → 외화) 체결의 원장 전기 (모델 B, 5줄. 스프레드 수익이 0이면 4줄). 시장가와 지정가가 같은 라인 구성을 쓴다.
 *
 * <pre>
 * 사용자 KRW            DEBIT  krwAmount
 * 시스템 FX 포지션 KRW  CREDIT 포지션 KRW
 * 시스템 스프레드 수익  CREDIT 스프레드 KRW   (0이면 뺌)
 * 시스템 FX 포지션 외화 DEBIT  외화 수령액
 * 사용자 외화           CREDIT 외화 수령액
 * </pre>
 *
 * 호출한 쪽의 트랜잭션 안에서 실행된다(잔액 갱신, 엔트리 기록, 주문 상태 전이를 한 트랜잭션으로).
 */
@Component
@RequiredArgsConstructor
public class BuyLedgerPoster {

	private final LedgerService ledgerService;
	private final SystemAccountService systemAccountService;

	/**
	 * @param txGroupId 거래 묶음 id. 같은 id는 두 번 전기되지 않는다(LEDGER_DUPLICATE_TX_GROUP)
	 * @return 전기한 txGroupId
	 */
	public String post(String txGroupId, Long krwAccountId, Long foreignAccountId, CurrencyCode target,
			BigDecimal krwAmount, MarketBuyCalculator.Result result) {
		TxGroup.Builder lines = TxGroup.builder(txGroupId)
				.debit(krwAccountId, CurrencyCode.KRW, krwAmount, result.appliedRate())
				.credit(systemAccountService.getId(AccountType.SYSTEM_FX_POSITION, CurrencyCode.KRW), CurrencyCode.KRW,
						result.positionKrw());
		if (result.spreadKrw().signum() > 0) {
			lines.credit(systemAccountService.getId(AccountType.SYSTEM_SPREAD_REVENUE, CurrencyCode.KRW), CurrencyCode.KRW,
					result.spreadKrw());
		}
		lines.debit(systemAccountService.getId(AccountType.SYSTEM_FX_POSITION, target), target, result.foreignAmount())
				.credit(foreignAccountId, target, result.foreignAmount(), result.appliedRate());
		return ledgerService.post(lines.build());
	}
}
