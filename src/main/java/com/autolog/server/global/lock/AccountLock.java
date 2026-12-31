package com.autolog.server.global.lock;

import java.util.function.Supplier;

/**
 * 계좌 단위 상호 배제. 같은 계좌에서 잔액을 줄이는 작업(시장가 매수, 지정가 체결)을 한 번에 하나만 실행해
 * "잔액 검사 → 차감"이 겹치지 않게 한다. 잔액을 줄이지 않는 작업(충전, 주문 취소)은 잡지 않고 {@code @Version}에 맡긴다
 * (Redis 장애가 그 작업까지 막지 않도록).
 *
 * <p><b>트랜잭션 바깥에서</b> 호출해야 한다. {@code action} 안에서 다른 빈의 {@code @Transactional} 메서드를 불러
 * 커밋까지 끝낸 뒤 락을 푼다. 트랜잭션 안에서 잡으면 커밋 전에 락이 풀려 다음 작업이 커밋 전 잔액을 읽는다.
 * {@code @Version}은 락이 뚫렸을 때(lease 만료, Redis 장애)의 2차 방어선이다.
 *
 * <p>락 단위는 <b>출금 계좌</b>(매수면 KRW 계좌)다. 잔액이 음수가 될 수 있는 쪽은 출금 계좌뿐이고,
 * 입금 계좌의 동시 갱신은 {@code @Version} 충돌(재시도 가능)로만 이어진다. 락을 하나만 잡으므로 순서 데드락이 없다.
 */
public interface AccountLock {

	/**
	 * @throws com.autolog.server.global.exception.BusinessException 대기 시간 안에 못 잡으면 ACCOUNT_LOCK_TIMEOUT(409),
	 *         락 저장소에 접속할 수 없으면 ACCOUNT_LOCK_UNAVAILABLE(503)
	 */
	<T> T executeWithLock(Long accountId, Supplier<T> action);
}
