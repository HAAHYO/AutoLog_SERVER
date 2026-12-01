package com.autolog.server.global.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** 브로커의 토픽 자동 생성을 끄고(docker-compose) 앱이 시작할 때 KafkaAdmin으로 만든다. */
@Configuration
public class KafkaTopicConfig {

	@Bean
	public NewTopic fxRateTopic() {
		return TopicBuilder.name(KafkaTopics.FX_RATE).partitions(3).replicas(1).build();
	}
}
