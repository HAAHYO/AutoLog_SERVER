package com.autolog.server.global.lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LocalAccountLockTest {

	private final LocalAccountLock lock = new LocalAccountLock(
			new AccountLockProperties("local", Duration.ofMillis(200), null));

	@Test
	void 같은_계좌의_작업은_동시에_실행되지_않는다() throws Exception {
		AtomicInteger running = new AtomicInteger();
		AtomicInteger maxRunning = new AtomicInteger();
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			for (int i = 0; i < 4; i++) {
				pool.submit(() -> lock.executeWithLock(1L, () -> {
					maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
					sleep(20);
					running.decrementAndGet();
					return null;
				}));
			}
		} finally {
			pool.shutdown();
			assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
		}
		assertThat(maxRunning.get()).isEqualTo(1);
	}

	@Test
	void 대기_시간_안에_못_잡으면_ACCOUNT_LOCK_TIMEOUT이다() throws Exception {
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<?> holder = pool.submit(() -> lock.executeWithLock(1L, () -> {
				held.countDown();
				await(release);
				return null;
			}));
			held.await();

			assertThatThrownBy(() -> lock.executeWithLock(1L, () -> null))
					.isInstanceOf(BusinessException.class)
					.extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_LOCK_TIMEOUT);

			release.countDown();
			holder.get(1, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void 작업이_예외로_끝나도_락이_풀린다() {
		assertThatThrownBy(() -> lock.executeWithLock(1L, () -> {
			throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
		})).isInstanceOf(BusinessException.class);

		assertThat(lock.executeWithLock(1L, () -> "ok")).isEqualTo("ok");
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
