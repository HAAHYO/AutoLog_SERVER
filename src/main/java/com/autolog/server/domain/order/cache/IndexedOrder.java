package com.autolog.server.domain.order.cache;

/**
 * 매칭 인덱스의 멤버. ZSet member 문자열은 {@code orderId:accountId}다.
 * 출금 계좌 id를 함께 담아 두면 매칭할 때 DB를 읽지 않고 체결 이벤트의 파티션 키(accountId)를 정할 수 있다.
 */
public record IndexedOrder(Long orderId, Long accountId) {

	private static final String SEPARATOR = ":";

	public String toMember() {
		return orderId + SEPARATOR + accountId;
	}

	public static IndexedOrder fromMember(String member) {
		int separator = member.indexOf(SEPARATOR);
		return new IndexedOrder(Long.valueOf(member.substring(0, separator)), Long.valueOf(member.substring(separator + 1)));
	}
}
