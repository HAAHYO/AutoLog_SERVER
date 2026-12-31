package com.autolog.server.domain.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.cache.LimitOrderIndex;
import com.autolog.server.domain.order.dto.request.LimitBuyRequest;
import com.autolog.server.domain.order.facade.LimitOrderFacade;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.domain.order.scheduler.LimitOrderIndexResync;
import com.autolog.server.domain.order.service.LimitOrderService;
import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.lock.AccountLock;
import com.autolog.server.global.money.CurrencyCode;
import com.redis.testcontainers.RedisContainer;
import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 실제 Redis로 지정가 인덱스(ZSet)와 Redisson 계좌 락을 확인한다. Docker가 없으면 건너뛴다(로컬). CI에서는 실행된다.
 */
@SpringBootTest(properties = {
		"fx.lock.provider=redisson",
		"fx.matching.enabled=true",
		// 테스트 중에는 재구축이 끼어들지 않게 한다(앱 시작 때 한 번만)
		"fx.matching.resync-interval=PT1H"
})
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class LimitOrderRedisIntegrationTest {

	@Container
	@ServiceConnection
	static RedisContainer redis = new RedisContainer("redis:7.4");

	@Autowired
	private LimitOrderFacade limitOrderFacade;

	@Autowired
	private FxOrderRepository fxOrderRepository;

	@Autowired
	private LimitOrderService limitOrderService;

	@Autowired
	private LimitOrderIndex index;

	@Autowired
	private LimitOrderIndexResync resync;

	@Autowired
	private AccountLock accountLock;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Test
	void 등록하면_커밋_뒤에_인덱스에_들어가고_취소하면_빠진다() {
		long userId = 9201L;
		long orderId = limitOrderFacade.register(userId, "limit-1",
				new LimitBuyRequest(CurrencyCode.USD, new BigDecimal("100000"), new BigDecimal("1200"))).orderId();
		assertThat(score(CurrencyCode.USD, orderId)).isEqualTo(1200.0);

		limitOrderService.cancel(userId, orderId);

		assertThat(score(CurrencyCode.USD, orderId)).isNull();
	}

	@Test
	void 인덱스는_적용환율_이상을_목표로_한_주문만_한_번씩_꺼낸다() {
		CurrencyCode currency = CurrencyCode.JPY;
		redisTemplate.delete(RedisKeys.buyOrders(currency));
		index.add(new IndexedOrder(1L, 1L), currency, new BigDecimal("920.96896"));
		index.add(new IndexedOrder(2L, 1L), currency, new BigDecimal("920.96895999"));
		index.add(new IndexedOrder(3L, 1L), currency, new BigDecimal("950"));

		// 경계(같음)는 꺼내고, 1e-8 작은 것은 남긴다
		assertThat(index.pollReachable(currency, new BigDecimal("920.96896"), 100))
				.extracting(IndexedOrder::orderId).containsExactly(1L, 3L);
		assertThat(index.pollReachable(currency, new BigDecimal("920.96896"), 100)).isEmpty();
		assertThat(index.pollReachable(currency, new BigDecimal("900"), 100))
				.extracting(IndexedOrder::orderId).containsExactly(2L);
	}

	@Test
	void 옛_형식_멤버는_꺼내면서_버리고_나머지는_돌려준다() {
		CurrencyCode currency = CurrencyCode.EUR;
		redisTemplate.delete(RedisKeys.buyOrders(currency));
		redisTemplate.opsForZSet().add(RedisKeys.buyOrders(currency), "77", 1500.0);
		index.add(new IndexedOrder(78L, 1L), currency, new BigDecimal("1500"));

		assertThat(index.pollReachable(currency, new BigDecimal("1400"), 100))
				.extracting(IndexedOrder::orderId).containsExactly(78L);
		assertThat(redisTemplate.opsForZSet().zCard(RedisKeys.buyOrders(currency))).isZero();
	}

	@Test
	void 재구축은_빠진_PENDING_주문을_넣고_종결_주문과_틀린_멤버를_뺀다() {
		long userId = 9202L;
		long pending = register(userId, "limit-1", "1210");
		long cancelled = register(userId, "limit-2", "1220");
		limitOrderService.cancel(userId, cancelled);
		Long accountId = fxOrderRepository.findById(pending).orElseThrow().getAccount().getId();
		String key = RedisKeys.buyOrders(CurrencyCode.USD);
		// 커밋 뒤 ZADD가 실패한 것처럼 PENDING 주문을 빼고, 취소 뒤 ZREM이 실패한 것처럼 종결 주문과 옛 형식 멤버를 넣는다
		redisTemplate.opsForZSet().remove(key, new IndexedOrder(pending, accountId).toMember());
		redisTemplate.opsForZSet().add(key, new IndexedOrder(cancelled, accountId).toMember(), 1220.0);
		redisTemplate.opsForZSet().add(key, "999999", 1230.0);

		resync.resync();

		assertThat(score(CurrencyCode.USD, pending)).isEqualTo(1210.0);
		assertThat(score(CurrencyCode.USD, cancelled)).isNull();
		assertThat(redisTemplate.opsForZSet().score(key, "999999")).isNull();
	}

	@Test
	void Redisson_락은_같은_계좌를_한_번에_하나만_잡는다() throws Exception {
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			pool.submit(() -> accountLock.executeWithLock(424242L, () -> {
				held.countDown();
				awaitQuietly(release);
				return null;
			}));
			assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

			// 기본 대기 3초 안에 못 잡는다
			assertThatThrownBy(() -> accountLock.executeWithLock(424242L, () -> null))
					.isInstanceOf(BusinessException.class)
					.extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_LOCK_TIMEOUT);
			// 다른 계좌는 바로 잡는다
			assertThat(accountLock.executeWithLock(424243L, () -> "ok")).isEqualTo("ok");
		} finally {
			release.countDown();
			pool.shutdown();
		}
		assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
		assertThat(accountLock.executeWithLock(424242L, () -> "ok")).isEqualTo("ok");
	}

	private long register(long userId, String key, String targetRate) {
		return limitOrderFacade.register(userId, key,
				new LimitBuyRequest(CurrencyCode.USD, new BigDecimal("100000"), new BigDecimal(targetRate))).orderId();
	}

	private Double score(CurrencyCode currency, long orderId) {
		Long accountId = fxOrderRepository.findById(orderId).orElseThrow().getAccount().getId();
		return redisTemplate.opsForZSet().score(RedisKeys.buyOrders(currency),
				new IndexedOrder(orderId, accountId).toMember());
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
