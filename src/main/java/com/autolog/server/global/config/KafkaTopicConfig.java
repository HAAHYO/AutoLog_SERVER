package com.autolog.server.global.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** 브로커의 토픽 자동 생성을 끄고(docker-compose) 앱이 시작할 때 KafkaAdmin으로 만든다. */
@Configuration
public class KafkaTopicConfig {

	private static final int ORDER_MATCHED_PARTITIONS = 3;

	@Bean
	public NewTopic fxRateTopic() {
		return TopicBuilder.name(KafkaTopics.FX_RATE).partitions(3).replicas(1).build();
	}

	@Bean
	public NewTopic fxOrderMatchedTopic() {
		return TopicBuilder.name(KafkaTopics.ORDER_MATCHED).partitions(ORDER_MATCHED_PARTITIONS).replicas(1).build();
	}

	/** DLT 레코드는 원본과 같은 파티션 번호로 가므로 파티션 수를 원본과 같게 둔다. */
	@Bean
	public NewTopic fxOrderMatchedDltTopic() {
		return TopicBuilder.name(KafkaTopics.ORDER_MATCHED_DLT).partitions(ORDER_MATCHED_PARTITIONS).replicas(1).build();
	}
}
