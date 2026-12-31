package com.autolog.server.global.config;

import com.autolog.server.domain.order.messaging.OrderMatchedRecoverer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * 체결 컨슈머 전용 리스너 팩토리: 재시도 후, 인프라 원인이면 PENDING으로 두고 그 밖이면 DLT ({@link OrderMatchedRecoverer}).
 *
 * <p>에러 핸들러를 빈으로 등록하지 않고 이 팩토리에만 붙인다. 빈으로 두면 Boot가 기본 팩토리(시세 리스너, DLT 리스너)에도
 * 붙여서, 시세 틱 실패까지 DLT로 보내거나 DLT 처리 실패를 다시 DLT로 보내는 순환이 생긴다.
 */
@Configuration
public class KafkaConsumerConfig {

	public static final String ORDER_EXECUTION_CONTAINER_FACTORY = "orderExecutionContainerFactory";

	/**
	 * 재시도 간격과 횟수: 2초 × 5회(약 10초, 시세 신선도 기준과 같은 규모). 그동안 같은 파티션의 다음 메시지는 기다린다.
	 * 락 대기 초과·{@code @Version} 충돌·DB 일시 오류는 대부분 이 안에서 풀린다.
	 */
	private static final long RETRY_INTERVAL_MILLIS = 2_000L;
	private static final long MAX_RETRIES = 5L;

	@Bean(ORDER_EXECUTION_CONTAINER_FACTORY)
	public ConcurrentKafkaListenerContainerFactory<Object, Object> orderExecutionContainerFactory(
			ConcurrentKafkaListenerContainerFactoryConfigurer configurer, ConsumerFactory<Object, Object> consumerFactory,
			KafkaTemplate<String, String> kafkaTemplate) {
		ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
		configurer.configure(factory, consumerFactory);

		// DLT 레코드는 원본과 같은 파티션 번호로 보낸다(같은 계좌 키 → 같은 파티션 유지). DLT 파티션 수 = 원본 파티션 수
		DeadLetterPublishingRecoverer deadLetter = new DeadLetterPublishingRecoverer(kafkaTemplate,
				(record, e) -> new TopicPartition(KafkaTopics.ORDER_MATCHED_DLT, record.partition()));
		DefaultErrorHandler errorHandler = new DefaultErrorHandler(new OrderMatchedRecoverer(deadLetter),
				new FixedBackOff(RETRY_INTERVAL_MILLIS, MAX_RETRIES));
		// 읽을 수 없는 메시지는 재시도해도 같으므로 바로 DLT
		errorHandler.addNotRetryableExceptions(UnreadableMessageException.class);
		factory.setCommonErrorHandler(errorHandler);
		return factory;
	}
}
