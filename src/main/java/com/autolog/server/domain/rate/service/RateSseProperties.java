package com.autolog.server.domain.rate.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 시세 SSE 설정(fx.sse.*).
 *
 * @param timeout           연결 하나의 최대 유지 시간. 지나면 서버가 닫고 클라이언트가 다시 연결한다
 * @param heartbeatInterval 프록시가 유휴 연결을 끊지 않도록 보내는 주석 이벤트 주기
 */
@ConfigurationProperties(prefix = "fx.sse")
public record RateSseProperties(Duration timeout, Duration heartbeatInterval) {

	public RateSseProperties {
		timeout = timeout == null ? Duration.ofMinutes(30) : timeout;
		heartbeatInterval = heartbeatInterval == null ? Duration.ofSeconds(15) : heartbeatInterval;
	}
}
