package com.autolog.server.global.config;

/**
 * Kafka 메시지를 읽을 수 없음(JSON 오류, 필수 값 누락). 재시도하지 않고 바로 DLT로 보낸다({@link KafkaConsumerConfig}).
 * HTTP 경계로 나가지 않는 컨슈머 내부 예외라서 BusinessException을 쓰지 않는다.
 */
public class UnreadableMessageException extends RuntimeException {

	public UnreadableMessageException(String message, Throwable cause) {
		super(message, cause);
	}
}
