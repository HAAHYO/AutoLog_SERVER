package com.autolog.server.global.config;

/** Kafka 토픽 이름. 토픽 이름은 여기에서만 정의한다. */
public final class KafkaTopics {

	/** 시세 틱. 키는 통화 코드라 같은 통화의 틱은 한 파티션에서 순서대로 처리된다. */
	public static final String FX_RATE = "fx-rate-topic";

	private KafkaTopics() {
	}
}
