package com.autolog.server.global.web;

/** 이 서버가 읽는 커스텀 요청 헤더 이름. {@code @RequestHeader}에 쓸 수 있도록 상수로 둔다. */
public final class RequestHeaders {

	/** 인증(PRODUCT Q8) 전 임시 사용자 식별 헤더 */
	public static final String USER_ID = "X-User-Id";
	public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

	private RequestHeaders() {
	}
}
