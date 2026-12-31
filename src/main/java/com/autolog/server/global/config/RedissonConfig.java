package com.autolog.server.global.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redisson 클라이언트 (계좌 분산 락, {@code fx.lock.provider=redisson}).
 * redisson-spring-boot-starter가 Boot 4.2를 지원하지 않아 코어로 직접 만든다. 접속 정보는 Spring Data Redis와 같은
 * {@link DataRedisConnectionDetails}에서 읽으므로 {@code spring.data.redis.*}와 Testcontainers {@code @ServiceConnection}을
 * 그대로 따른다. 단일 서버만 지원한다(docker-compose와 같음).
 */
@Configuration
@ConditionalOnProperty(prefix = "fx.lock", name = "provider", havingValue = "redisson", matchIfMissing = true)
public class RedissonConfig {

	/** 명령 응답과 접속 대기 상한. spring.data.redis.timeout(1초)과 맞춘다 */
	private static final int TIMEOUT_MILLIS = 1_000;

	@Bean(destroyMethod = "shutdown")
	public RedissonClient redissonClient(DataRedisConnectionDetails connectionDetails) {
		DataRedisConnectionDetails.Standalone standalone = connectionDetails.getStandalone();
		Config config = new Config();
		// 앱 시작 시 Redis에 바로 접속하지 않는다. Redis가 늦게 떠도 앱은 뜨고, 첫 락 요청 때 접속한다.
		config.setLazyInitialization(true);
		SingleServerConfig server = config.useSingleServer()
				.setAddress("redis://" + standalone.getHost() + ":" + standalone.getPort())
				.setDatabase(standalone.getDatabase())
				.setTimeout(TIMEOUT_MILLIS)
				.setConnectTimeout(TIMEOUT_MILLIS)
				// 기본 재시도(3회, 1.5초 간격)면 Redis 장애 때 요청 스레드가 수 초씩 묶인다. 바로 503으로 돌려준다
				.setRetryAttempts(0);
		if (connectionDetails.getUsername() != null) {
			server.setUsername(connectionDetails.getUsername());
		}
		if (connectionDetails.getPassword() != null) {
			server.setPassword(connectionDetails.getPassword());
		}
		return Redisson.create(config);
	}
}
