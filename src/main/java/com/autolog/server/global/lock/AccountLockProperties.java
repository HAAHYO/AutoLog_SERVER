package com.autolog.server.global.lock;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 계좌 락 설정(fx.lock.*).
 *
 * @param provider  {@code redisson}(기본, 여러 인스턴스) 또는 {@code local}(JVM 안, 단일 인스턴스·테스트·no-infra)
 * @param waitTime  락을 기다리는 최대 시간. 넘으면 409(재시도 가능)
 * @param leaseTime 락 자동 해제 시간. watchdog(-1) 대신 고정값을 쓴다: 처리(트랜잭션 + Redis 시세 조회 1초 상한)는
 *                  보통 수백 ms라 10초면 충분하고, 프로세스가 멈췄을 때 락이 무기한 남지 않는다.
 *                  처리 도중 lease가 끝나는 경우는 {@code @Version}이 막는다.
 */
@ConfigurationProperties(prefix = "fx.lock")
public record AccountLockProperties(String provider, Duration waitTime, Duration leaseTime) {

	public AccountLockProperties {
		provider = provider == null ? "redisson" : provider;
		waitTime = waitTime == null ? Duration.ofSeconds(3) : waitTime;
		leaseTime = leaseTime == null ? Duration.ofSeconds(10) : leaseTime;
	}
}
