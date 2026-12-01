package com.autolog.server.domain.rate.messaging;

import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.config.KafkaTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 시세 틱을 fx-rate-topic으로 발행한다. 키는 통화 코드(통화별 순서 보장). */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateTickPublisher {

	private final KafkaTemplate<String, String> kafkaTemplate;
	private final JsonMapper jsonMapper;

	/** 비동기로 보낸다. 실패하면 경고만 남긴다(다음 틱이 곧 다시 나가므로 재시도하지 않음). */
	public void publish(RateSnapshot snapshot) {
		String payload = jsonMapper.writeValueAsString(RateTickMessage.of(snapshot));
		kafkaTemplate.send(KafkaTopics.FX_RATE, snapshot.currency().name(), payload)
				.whenComplete((result, e) -> {
					if (e != null) {
						log.warn("Failed to publish rate tick: {} - {}", snapshot.currency(), e.getMessage());
					}
				});
	}
}
