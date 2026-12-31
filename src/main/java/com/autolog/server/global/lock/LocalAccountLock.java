package com.autolog.server.global.lock;

import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * JVM 안의 계좌 락 ({@code fx.lock.provider=local}). 단일 인스턴스, 테스트(H2), Redis 없는 로컬(no-infra)용.
 * 계좌마다 락 객체를 만들지 않고 고정 개수의 줄무늬(stripe) 락에 나눠 담는다(계좌가 늘어도 메모리가 늘지 않음).
 * 다른 계좌가 같은 줄무늬에 걸리면 서로 기다릴 뿐 정합성은 같다. lease는 없다.
 */
@Component
@ConditionalOnProperty(prefix = "fx.lock", name = "provider", havingValue = "local")
@RequiredArgsConstructor
public class LocalAccountLock implements AccountLock {

	private static final int STRIPES = 256;

	private final ReentrantLock[] locks = newLocks();
	private final AccountLockProperties properties;

	@Override
	public <T> T executeWithLock(Long accountId, Supplier<T> action) {
		ReentrantLock lock = locks[Math.floorMod(accountId.hashCode(), STRIPES)];
		try {
			if (!lock.tryLock(properties.waitTime().toMillis(), TimeUnit.MILLISECONDS)) {
				throw new BusinessException(ErrorCode.ACCOUNT_LOCK_TIMEOUT);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BusinessException(ErrorCode.ACCOUNT_LOCK_TIMEOUT, "계좌 락 대기 중 중단되었습니다.");
		}
		try {
			return action.get();
		} finally {
			lock.unlock();
		}
	}

	private static ReentrantLock[] newLocks() {
		ReentrantLock[] locks = new ReentrantLock[STRIPES];
		for (int i = 0; i < STRIPES; i++) {
			locks[i] = new ReentrantLock();
		}
		return locks;
	}
}
