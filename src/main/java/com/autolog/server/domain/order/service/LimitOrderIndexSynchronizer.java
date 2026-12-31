package com.autolog.server.domain.order.service;

import com.autolog.server.domain.order.cache.LimitOrderIndex;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * DB 커밋 뒤에 매칭 인덱스를 고친다. Redis가 실패해도 이미 커밋된 요청을 실패로 만들지 않는다(경고만 남김).
 * 그 사이 어긋난 인덱스는 {@link LimitOrderIndexResync}가 DB 기준으로 다시 맞춘다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LimitOrderIndexSynchronizer {

	private final LimitOrderIndex index;

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onCommitted(LimitOrderIndexEvent event) {
		try {
			if (event instanceof LimitOrderIndexEvent.Indexed indexed) {
				index.add(indexed.orderId(), indexed.currency(), indexed.targetRate());
			} else {
				index.remove(event.orderId(), event.currency());
			}
		} catch (DataAccessException e) {
			log.warn("Failed to update limit order index: {} - {}", event, e.getMessage());
		}
	}
}
