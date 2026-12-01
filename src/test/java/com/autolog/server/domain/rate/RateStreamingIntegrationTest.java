package com.autolog.server.domain.rate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.domain.rate.messaging.RateTickPublisher;
import com.autolog.server.domain.rate.service.CurrentRateProvider;
import com.autolog.server.domain.rate.service.RateQuote;
import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.money.CurrencyCode;
import com.redis.testcontainers.RedisContainer;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * 실제 Redis·Kafka로 시세 파이프라인을 확인한다: 발행 → fx-rate-topic → 컨슈머 → Redis 최신 시세 → SSE.
 * Docker가 없으면 건너뛴다(로컬). CI에서는 실행된다.
 */
@SpringBootTest(properties = {
		"fx.rate.provider=redis",
		"spring.kafka.admin.auto-create=true",
		"spring.kafka.listener.auto-startup=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class RateStreamingIntegrationTest {

	@Container
	@ServiceConnection
	static RedisContainer redis = new RedisContainer("redis:7.4");

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.0");

	@Autowired
	private LatestRateCache latestRateCache;

	@Autowired
	private RateTickPublisher publisher;

	@Autowired
	private CurrentRateProvider rateProvider;

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private Clock clock;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Test
	void Redis_최신_시세는_더_과거이거나_같은_관측_시각의_틱으로_덮어쓰지_않는다() {
		Instant t0 = Instant.parse("2026-12-01T00:00:00Z");

		assertThat(latestRateCache.saveIfNewer(eur("1480.10", t0.plusSeconds(2)))).isTrue();
		assertThat(latestRateCache.saveIfNewer(eur("1480.00", t0.plusSeconds(1)))).isFalse();
		assertThat(latestRateCache.saveIfNewer(eur("1480.20", t0.plusSeconds(2)))).isFalse();

		RateSnapshot saved = latestRateCache.find(CurrencyCode.EUR).orElseThrow();
		assertThat(saved.baseRate()).isEqualByComparingTo("1480.10");
		assertThat(saved.observedAt()).isEqualTo(t0.plusSeconds(2));
	}

	@Test
	void 필드가_빠진_Redis_시세는_없는_것으로_본다() {
		redisTemplate.delete(RedisKeys.latestRate(CurrencyCode.EUR));
		redisTemplate.opsForHash().put(RedisKeys.latestRate(CurrencyCode.EUR), "baseRate", "1480.00");

		assertThat(latestRateCache.find(CurrencyCode.EUR)).isEmpty();
	}

	@Test
	void 발행한_틱이_Kafka를_거쳐_Redis에_저장되고_체결_시세로_쓰인다() {
		// 컨슈머는 latest부터 읽으므로, 파티션 할당 전에 보낸 틱은 놓칠 수 있다. 받을 때까지 새 틱을 다시 보낸다.
		Instant firstSentAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
		await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
			publisher.publish(new RateSnapshot(CurrencyCode.USD, new BigDecimal("1351.25"), Instant.now(clock), "TEST"));
			assertThat(latestRateCache.find(CurrencyCode.USD))
					.hasValueSatisfying(s -> assertThat(s.observedAt()).isAfterOrEqualTo(firstSentAt));
		});

		RateQuote quote = rateProvider.getQuote(CurrencyCode.USD);
		assertThat(quote.baseRate()).isEqualByComparingTo("1351.25");
		assertThat(quote.source()).isEqualTo("TEST");
	}

	@Test
	void SSE_구독자는_새_틱을_rate_이벤트로_받는다() throws Exception {
		MvcResult result = mockMvc.perform(get("/api/v1/rates/stream"))
				.andExpect(request().asyncStarted())
				.andReturn();

		await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
			publisher.publish(new RateSnapshot(CurrencyCode.JPY, new BigDecimal("906.01"), Instant.now(clock), "TEST"));
			assertThat(result.getResponse().getContentAsString())
					.contains("event:rate")
					.contains("\"currency\":\"JPY\"")
					.contains("\"baseRate\":\"906.01\"");
		});
	}

	private static RateSnapshot eur(String rate, Instant observedAt) {
		return new RateSnapshot(CurrencyCode.EUR, new BigDecimal(rate), observedAt, "TEST");
	}
}
