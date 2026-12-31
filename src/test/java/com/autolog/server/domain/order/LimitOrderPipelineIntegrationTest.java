package com.autolog.server.domain.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.autolog.server.domain.account.dto.request.DepositRequest;
import com.autolog.server.domain.account.entity.AccountType;
import com.autolog.server.domain.account.facade.DepositFacade;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.dto.request.LimitBuyRequest;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.facade.LimitOrderFacade;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.domain.rate.messaging.RateTickPublisher;
import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.money.CurrencyCode;
import com.redis.testcontainers.RedisContainer;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * 실제 Redis·Kafka로 지정가 파이프라인을 확인한다: 등록 → (커밋 뒤) ZSet → 시세 틱 → 매칭 → fx-order-matched →
 * 체결 컨슈머(Redisson 락) → COMPLETED. 인덱스와 락 단독 검증은 LimitOrderRedisIntegrationTest.
 * Docker가 없으면 건너뛴다(로컬). CI에서는 실행된다.
 */
@SpringBootTest(properties = {
		"fx.rate.provider=redis",
		"fx.lock.provider=redisson",
		"fx.matching.enabled=true",
		// 테스트 중에는 재구축이 끼어들지 않게 한다(앱 시작 때 한 번만)
		"fx.matching.resync-interval=PT1H",
		"spring.kafka.admin.auto-create=true",
		"spring.kafka.listener.auto-startup=true"
})
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class LimitOrderPipelineIntegrationTest {

	@Container
	@ServiceConnection
	static RedisContainer redis = new RedisContainer("redis:7.4");

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.0");

	@Autowired
	private DepositFacade depositFacade;

	@Autowired
	private LimitOrderFacade limitOrderFacade;

	@Autowired
	private FxOrderRepository fxOrderRepository;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private RateTickPublisher ratePublisher;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private Clock clock;

	@Test
	void 목표환율에_도달한_틱이_오면_Kafka를_거쳐_체결된다() {
		long userId = 9101L;
		depositFacade.deposit(userId, "dep-1", new DepositRequest(new BigDecimal("200000")));
		// 1350 × 1.0175 = 1373.625 ≤ 1400 → 체결 / 1300 → 대기
		long reachable = register(userId, "limit-1", "1400");
		long unreachable = register(userId, "limit-2", "1300");

		// 컨슈머 파티션 할당 전에 보낸 틱은 놓칠 수 있으므로(latest), 체결될 때까지 새 틱을 다시 보낸다
		await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
			ratePublisher.publish(new RateSnapshot(CurrencyCode.USD, new BigDecimal("1350.00"), Instant.now(clock), "TEST"));
			assertThat(status(reachable)).isEqualTo(OrderStatus.COMPLETED);
		});

		FxOrder order = fxOrderRepository.findById(reachable).orElseThrow();
		assertThat(order.getAppliedRate()).isEqualByComparingTo("1373.625");
		assertThat(order.getRateSource()).isEqualTo("TEST");
		assertThat(accountRepository.findByUserIdAndCurrencyAndType(userId, CurrencyCode.KRW, AccountType.USER)
				.orElseThrow().getBalance()).isEqualByComparingTo("100000");
		assertThat(status(unreachable)).isEqualTo(OrderStatus.PENDING);
		assertThat(redisTemplate.opsForZSet().score(RedisKeys.buyOrders(CurrencyCode.USD),
				new IndexedOrder(unreachable, order.getAccount().getId()).toMember())).isEqualTo(1300.0);
	}

	private long register(long userId, String key, String targetRate) {
		return limitOrderFacade.register(userId, key,
				new LimitBuyRequest(CurrencyCode.USD, new BigDecimal("100000"), new BigDecimal(targetRate))).orderId();
	}

	private OrderStatus status(long orderId) {
		return fxOrderRepository.findById(orderId).orElseThrow().getStatus();
	}
}
