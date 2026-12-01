package com.autolog.server.domain.account.service;

import com.autolog.server.domain.account.dto.response.AccountListResponse;
import com.autolog.server.domain.account.dto.response.AccountResponse;
import com.autolog.server.domain.account.entity.Account;
import com.autolog.server.domain.account.entity.AccountType;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AccountService {

	private final AccountRepository accountRepository;
	private final UserAccountOpener userAccountOpener;

	public AccountListResponse getMyAccounts(Long userId) {
		return new AccountListResponse(accountRepository.findAllByUserIdOrderByIdAsc(userId).stream()
				.map(AccountResponse::from)
				.toList());
	}

	/**
	 * 사용자의 통화 계좌 id를 돌려주고, 없으면 개설한다.
	 *
	 * <p>트랜잭션 없이(NOT_SUPPORTED) 실행한다. 동시 개설로 유니크 위반이 나면 다시 조회하는데,
	 * 하나의 트랜잭션 안에서 다시 읽으면 MySQL 기본 격리 수준(REPEATABLE READ)의 스냅샷 때문에
	 * 다른 트랜잭션이 방금 만든 계좌가 보이지 않는다. 그래서 비즈니스 트랜잭션보다 먼저 호출해야 한다.
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public Long getOrOpenUserAccountId(Long userId, CurrencyCode currency) {
		return findUserAccountId(userId, currency)
				.orElseGet(() -> openOrFind(userId, currency));
	}

	/**
	 * 여러 통화의 사용자 계좌 id를 한 번에 돌려주고, 없는 통화만 개설한다.
	 * 계좌가 모두 있으면 조회 한 번으로 끝난다. 트랜잭션 조건은 {@link #getOrOpenUserAccountId}와 같다.
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public Map<CurrencyCode, Long> getOrOpenUserAccountIds(Long userId, Set<CurrencyCode> currencies) {
		Map<CurrencyCode, Long> ids = new EnumMap<>(CurrencyCode.class);
		accountRepository.findAllByUserIdAndTypeAndCurrencyInOrderByIdAsc(userId, AccountType.USER, currencies)
				.forEach(account -> ids.put(account.getCurrency(), account.getId()));
		for (CurrencyCode currency : currencies) {
			if (!ids.containsKey(currency)) {
				ids.put(currency, openOrFind(userId, currency));
			}
		}
		return ids;
	}

	/**
	 * 계좌의 현재 잔액(캐시).
	 *
	 * <p>원장 전기 직후의 잔액을 응답에 담으려면 <b>전기한 트랜잭션 안에서</b> 호출해야 한다.
	 * 같은 영속성 컨텍스트의 계좌 엔티티를 읽기 때문에 방금 반영한 값이 보인다.
	 * 트랜잭션 밖에서 부르거나 전기가 벌크 UPDATE·별도 트랜잭션으로 바뀌면 이 전제가 깨진다.
	 */
	public BigDecimal getBalance(Long accountId) {
		return accountRepository.findById(accountId)
				.map(Account::getBalance)
				.orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));
	}

	private Long openOrFind(Long userId, CurrencyCode currency) {
		try {
			return userAccountOpener.open(userId, currency);
		} catch (DataIntegrityViolationException e) {
			return findUserAccountId(userId, currency).orElseThrow(() -> e);
		}
	}

	private Optional<Long> findUserAccountId(Long userId, CurrencyCode currency) {
		return accountRepository.findByUserIdAndCurrencyAndType(userId, currency, AccountType.USER)
				.map(Account::getId);
	}
}
