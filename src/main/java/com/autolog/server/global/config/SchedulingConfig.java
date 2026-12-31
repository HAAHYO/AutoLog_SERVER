package com.autolog.server.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** {@code @Scheduled} 작업(Mock Market, SSE heartbeat, 지정가 인덱스 재구축). 단일 인스턴스를 전제로 한다. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
