package com.autolog.server.domain.order.service;

import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.cache.LimitOrderIndex;
import com.autolog.server.domain.order.messaging.OrderMatchedMessage;
import com.autolog.server.domain.order.messaging.OrderMatchedPublisher;
import com.autolog.server.domain.rate.service.AppliedRateCalculator;
import com.autolog.server.domain.rate.service.FxRateProperties;
import com.autolog.server.domain.rate.service.LatestRateUpdated;
import com.autolog.server.domain.rate.service.RateSnapshot;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.money.FxSide;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 지정가 매칭 엔진. 최신 시세가 바뀔 때마다 그 시세의 적용환율로 체결 후보를 인덱스(ZSet)에서 꺼내 fx-order-matched로 넘긴다.
 * DB를 읽지 않는다. 체결 여부의 최종 판정은 체결 컨슈머가 체결 시점의 시세와 DB 값(BigDecimal)으로 다시 한다.
 *
 * <p>시세 리스너 스레드에서 동기로 돈다. 여기서 난 예외는 시세 반영·SSE 전송을 막지 않도록 경고로 남기고 삼킨다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LimitOrderMatcher {

	/** 한 번에 꺼낼 후보 수와, 틱 하나에서 반복할 최대 횟수(빈 결과 확인 포함). 남은 후보는 다음 틱에서 꺼낸다. */
	static final int BATCH_SIZE = 100;
	static final int MAX_BATCHES_PER_TICK = 10;

	private final LimitOrderIndex index;
	private final OrderMatchedPublisher publisher;
	private final AppliedRateCalculator appliedRateCalculator;
	private final FxRateProperties rateProperties;
	private final Clock clock;

	@EventListener
	public void onLatestRateUpdated(LatestRateUpdated event) {
		RateSnapshot snapshot = event.snapshot();
		BigDecimal spreadRate = rateProperties.spreadRates().get(snapshot.currency());
		if (spreadRate == null) {
			log.warn("No spread rate for matching: {}", snapshot.currency());
			return;
		}
		try {
			// 우대율이 고객마다 달라지면(Q8) 가장 큰 우대율(가장 낮은 적용환율)로 후보를 넓혀 꺼내야 한다
			BigDecimal appliedRate = appliedRateCalculator.calculate(snapshot.baseRate(), spreadRate,
					rateProperties.defaultPreferentialRate(), FxSide.BUY);
			match(snapshot, appliedRate);
		} catch (BusinessException | DataAccessException e) {
			log.warn("Failed to match limit orders: {} - {}", snapshot.currency(), e.getMessage());
		} catch (RuntimeException e) {
			// 예상하지 못한 오류도 시세 수신(리스너 재시도로 같은 틱 반복)과 SSE를 멈추지 않게 여기서 끊는다
			log.error("Unexpected error while matching limit orders: {}", snapshot.currency(), e);
		}
	}

	private void match(RateSnapshot snapshot, BigDecimal appliedRate) {
		Instant now = Instant.now(clock);
		for (int batch = 0; batch < MAX_BATCHES_PER_TICK; batch++) {
			List<IndexedOrder> polled = index.pollReachable(snapshot.currency(), appliedRate, BATCH_SIZE);
			if (polled.isEmpty()) {
				return;
			}
			// 형식이 틀린 멤버는 걸러진 뒤라 개수가 BATCH_SIZE보다 작아도 후보가 남았을 수 있다. 빈 결과가 나올 때까지 꺼낸다
			polled.forEach(order -> publish(order, snapshot, now));
		}
	}

	private void publish(IndexedOrder order, RateSnapshot snapshot, Instant now) {
		OrderMatchedMessage message = new OrderMatchedMessage(UUID.randomUUID(), order.orderId(), order.accountId(),
				snapshot.currency(), snapshot.baseRate(), snapshot.observedAt(), now);
		try {
			publisher.publish(message);
		} catch (RuntimeException e) {
			// send()가 동기로 실패한 경우(메타데이터 대기 초과 등). 인덱스 재구축이 PENDING 주문을 다시 넣는다.
			log.warn("Failed to publish order matched: order={} - {}", order.orderId(), e.getMessage());
		}
	}
}
