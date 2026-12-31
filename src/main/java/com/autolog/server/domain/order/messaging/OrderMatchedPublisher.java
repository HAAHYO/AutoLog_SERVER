package com.autolog.server.domain.order.messaging;

import com.autolog.server.global.config.KafkaTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 매칭된 지정가 주문을 fx-order-matched로 발행한다. 키는 출금 계좌 id. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderMatchedPublisher {

	private final KafkaTemplate<String, String> kafkaTemplate;
	private final JsonMapper jsonMapper;

	/**
	 * 비동기로 보낸다. 실패하면 경고만 남긴다. 그 주문은 이미 인덱스에서 꺼냈으므로, 인덱스 재구축
	 * ({@code LimitOrderIndexResync}, 기본 5분)이 DB의 PENDING 상태를 보고 다시 넣을 때까지 매칭되지 않는다.
	 */
	public void publish(OrderMatchedMessage message) {
		String payload = jsonMapper.writeValueAsString(message);
		kafkaTemplate.send(KafkaTopics.ORDER_MATCHED, message.accountId().toString(), payload)
				.whenComplete((result, e) -> {
					if (e != null) {
						log.warn("Failed to publish order matched: order={} - {}", message.orderId(), e.getMessage());
					}
				});
	}
}
