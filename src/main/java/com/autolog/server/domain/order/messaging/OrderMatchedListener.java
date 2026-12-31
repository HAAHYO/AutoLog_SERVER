package com.autolog.server.domain.order.messaging;

import com.autolog.server.domain.order.facade.LimitOrderExecutionFacade;
import com.autolog.server.global.config.KafkaConsumerConfig;
import com.autolog.server.global.config.KafkaTopics;
import com.autolog.server.global.config.UnreadableMessageException;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 체결 컨슈머 (fx-order-matched). 모든 인스턴스가 같은 그룹이라 한 메시지는 한 곳에서만 처리된다.
 * 처음 뜬 그룹이 그 전에 쌓인 메시지를 놓치지 않도록 earliest부터 읽는다. 처리 결과는 주문 상태로 멱등하다.
 */
@Component
@RequiredArgsConstructor
public class OrderMatchedListener {

	private final LimitOrderExecutionFacade executionFacade;
	private final JsonMapper jsonMapper;

	@KafkaListener(
			topics = KafkaTopics.ORDER_MATCHED,
			groupId = KafkaTopics.EXECUTION_GROUP,
			containerFactory = KafkaConsumerConfig.ORDER_EXECUTION_CONTAINER_FACTORY,
			properties = "auto.offset.reset=earliest"
	)
	public void onMessage(String payload) {
		OrderMatchedMessage message = read(jsonMapper, payload);
		executionFacade.execute(message.orderId(), message.accountId());
	}

	static OrderMatchedMessage read(JsonMapper jsonMapper, String payload) {
		OrderMatchedMessage message;
		try {
			message = jsonMapper.readValue(payload, OrderMatchedMessage.class);
		} catch (JacksonException e) {
			throw new UnreadableMessageException("Unreadable order matched message", e);
		}
		if (message == null || message.orderId() == null || message.accountId() == null) {
			throw new UnreadableMessageException("Order matched message without orderId/accountId: " + payload, null);
		}
		return message;
	}
}
