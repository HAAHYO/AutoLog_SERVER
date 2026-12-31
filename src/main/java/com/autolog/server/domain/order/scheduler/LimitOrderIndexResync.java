package com.autolog.server.domain.order.scheduler;

import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.cache.LimitOrderIndex;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.entity.OrderType;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * DB의 PENDING 지정가 주문을 매칭 인덱스(ZSet)에 다시 넣는다. 앱이 뜰 때 한 번, 이후 {@code fx.matching.resync-interval}마다.
 *
 * <p>인덱스가 DB와 어긋나는 경우를 메운다: Redis 재시작으로 ZSet이 비었을 때, 커밋 뒤 ZADD가 실패했을 때,
 * 인덱스에서 꺼낸 뒤 체결 이벤트 발행 전에 프로세스가 죽었을 때. ZADD는 같은 멤버를 덮어쓰므로 여러 번 해도 같다.
 * 지금 체결 중인 주문을 다시 넣어 한 번 더 매칭되더라도, 체결 컨슈머가 PENDING이 아닌 주문을 건너뛰므로 두 번 체결되지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "fx.matching", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class LimitOrderIndexResync {

	private final FxOrderRepository fxOrderRepository;
	private final LimitOrderIndex index;

	@Scheduled(fixedDelayString = "${fx.matching.resync-interval:PT5M}")
	public void resync() {
		List<FxOrder> pending = fxOrderRepository.findAllByOrderTypeAndStatusOrderByIdAsc(OrderType.LIMIT,
				OrderStatus.PENDING);
		try {
			pending.forEach(order -> index.add(new IndexedOrder(order.getId(), order.getAccount().getId()),
					order.getTargetCurrency(), order.getTargetRate()));
			log.debug("Limit order index resynced: {} pending orders", pending.size());
		} catch (DataAccessException e) {
			log.warn("Failed to resync limit order index: {}", e.getMessage());
		}
	}
}
