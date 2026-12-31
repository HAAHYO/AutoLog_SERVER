package com.autolog.server.global.lock;

import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Redisson 분산 락 {@code lock:account:{accountId}} ({@code fx.lock.provider=redisson}, 기본). */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "fx.lock", name = "provider", havingValue = "redisson", matchIfMissing = true)
@RequiredArgsConstructor
public class RedissonAccountLock implements AccountLock {

	private final RedissonClient redissonClient;
	private final AccountLockProperties properties;

	@Override
	public <T> T executeWithLock(Long accountId, Supplier<T> action) {
		RLock lock = redissonClient.getLock(RedisKeys.accountLock(accountId));
		acquire(lock, accountId);
		try {
			return action.get();
		} finally {
			release(lock, accountId);
		}
	}

	private void acquire(RLock lock, Long accountId) {
		boolean acquired;
		try {
			acquired = lock.tryLock(properties.waitTime().toMillis(), properties.leaseTime().toMillis(),
					TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BusinessException(ErrorCode.ACCOUNT_LOCK_TIMEOUT, "계좌 락 대기 중 중단되었습니다.");
		} catch (RedisException e) {
			log.warn("Failed to acquire account lock: {} - {}", accountId, e.getMessage());
			throw new BusinessException(ErrorCode.ACCOUNT_LOCK_UNAVAILABLE);
		}
		if (!acquired) {
			throw new BusinessException(ErrorCode.ACCOUNT_LOCK_TIMEOUT);
		}
	}

	/** lease가 이미 끝났으면 다른 스레드가 잡은 락일 수 있으므로, 내가 가진 경우에만 푼다. */
	private void release(RLock lock, Long accountId) {
		try {
			if (lock.isHeldByCurrentThread()) {
				lock.unlock();
			} else {
				log.warn("Account lock lease expired before release: {}", accountId);
			}
		} catch (RedisException e) {
			// 커밋은 이미 끝났다. 락은 lease가 지나면 풀린다.
			log.warn("Failed to release account lock: {} - {}", accountId, e.getMessage());
		}
	}
}
