package com.autolog.server.global.config;

/** Kafka 토픽 이름. 토픽 이름은 여기에서만 정의한다. */
public final class KafkaTopics {

	/** 시세 틱. 키는 통화 코드라 같은 통화의 틱은 한 파티션에서 순서대로 처리된다. */
	public static final String FX_RATE = "fx-rate-topic";

	/** 지정가 주문 매칭(체결 요청). 키는 출금 계좌 id라 같은 계좌의 체결은 한 파티션에서 순서대로 처리된다. */
	public static final String ORDER_MATCHED = "fx-order-matched";

	/** 재시도를 다 쓴 체결 요청. 원본과 같은 파티션 번호로 보낸다(파티션 수가 같아야 함). */
	public static final String ORDER_MATCHED_DLT = ORDER_MATCHED + ".DLT";

	/** 체결 컨슈머 그룹. 인스턴스가 여럿이어도 한 메시지는 한 인스턴스만 처리한다(시세 컨슈머와 반대). */
	public static final String EXECUTION_GROUP = "autolog-execution";

	private KafkaTopics() {
	}
}
