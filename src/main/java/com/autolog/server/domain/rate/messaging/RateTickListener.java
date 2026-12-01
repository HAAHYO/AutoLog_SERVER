package com.autolog.server.domain.rate.messaging;

import com.autolog.server.domain.rate.service.RateStreamService;
import com.autolog.server.global.config.KafkaTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * fx-rate-topic 컨슈머. 인스턴스마다 다른 컨슈머 그룹을 써서 모든 인스턴스가 모든 틱을 받는다
 * (각 인스턴스가 자기에게 연결된 SSE 클라이언트에 보내야 하므로). 지난 틱은 필요 없어서 latest부터 읽는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateTickListener {

	private final RateStreamService rateStreamService;
	private final JsonMapper jsonMapper;

	@KafkaListener(
			topics = KafkaTopics.FX_RATE,
			groupId = "autolog-rate-#{T(java.util.UUID).randomUUID()}",
			properties = "auto.offset.reset=latest"
	)
	public void onMessage(String payload) {
		RateTickMessage message;
		try {
			message = jsonMapper.readValue(payload, RateTickMessage.class);
		} catch (JacksonException e) {
			// 시세 틱은 곧 다음 틱이 오므로, 읽을 수 없는 메시지는 재시도·DLQ 없이 버린다.
			log.warn("Dropped unreadable rate tick: {}", e.getMessage());
			return;
		}
		if (message == null) {
			// JSON null. 재시도해도 같으므로 버린다
			log.warn("Dropped null rate tick");
			return;
		}
		rateStreamService.onTick(message.toSnapshot());
	}
}
