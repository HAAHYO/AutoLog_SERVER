package com.autolog.server.domain.order.cache;

import java.util.Optional;

/**
 * 매칭 인덱스의 멤버. ZSet member 문자열은 {@code orderId:accountId}다.
 * 출금 계좌 id를 함께 담아 두면 매칭할 때 DB를 읽지 않고 체결 이벤트의 파티션 키(accountId)를 정할 수 있다.
 */
public record IndexedOrder(Long orderId, Long accountId) {

	private static final String SEPARATOR = ":";

	public String toMember() {
		return orderId + SEPARATOR + accountId;
	}

	/**
	 * @return 형식이 틀리면(옛 형식 {@code orderId}만 있는 멤버, 수동 수정) 비어 있음. 그런 주문은 인덱스 재구축이 새 형식으로 다시 넣는다
	 */
	public static Optional<IndexedOrder> fromMember(String member) {
		int separator = member.indexOf(SEPARATOR);
		if (separator <= 0) {
			return Optional.empty();
		}
		try {
			return Optional.of(new IndexedOrder(Long.valueOf(member.substring(0, separator)),
					Long.valueOf(member.substring(separator + 1))));
		} catch (NumberFormatException e) {
			return Optional.empty();
		}
	}
}
