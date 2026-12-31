package com.autolog.server.domain.order.messaging;

import com.autolog.server.domain.order.facade.LimitOrderExecutionFacade;
import com.autolog.server.global.config.KafkaTopics;
import com.autolog.server.global.config.UnreadableMessageException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 재시도를 다 쓴 체결 요청(fx-order-matched.DLT)의 보상 처리: 주문을 FAILED로 남긴다(이미 종결됐으면 그대로 둠).
 * 기본 리스너 팩토리를 쓰므로 여기서 난 예외는 다시 DLT로 가지 않고 기본 재시도 후 로그로 남는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderMatchedDltListener {

	private final LimitOrderExecutionFacade executionFacade;
	private final JsonMapper jsonMapper;

	@KafkaListener(
			topics = KafkaTopics.ORDER_MATCHED_DLT,
			groupId = KafkaTopics.EXECUTION_GROUP + "-dlt",
			properties = "auto.offset.reset=earliest"
	)
	public void onMessage(String payload) {
		OrderMatchedMessage message;
		try {
			message = OrderMatchedListener.read(jsonMapper, payload);
		} catch (UnreadableMessageException e) {
			// 어떤 주문인지 알 수 없어 보상할 수 없다. 수동 확인용으로 원문을 남긴다
			log.error("Dropped unreadable dead-lettered order matched message: {}", payload, e);
			return;
		}
		executionFacade.failAfterRetries(message.orderId(), message.accountId());
	}
}
