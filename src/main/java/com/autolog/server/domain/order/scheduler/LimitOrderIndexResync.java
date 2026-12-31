package com.autolog.server.domain.order.scheduler;

import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.cache.LimitOrderIndex;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.entity.OrderType;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 매칭 인덱스(ZSet)를 DB의 PENDING 지정가 주문에 맞춘다. 앱이 뜰 때 한 번, 이후 {@code fx.matching.resync-interval}마다.
 *
 * <ul>
 *   <li>빠진 PENDING 주문을 넣는다: Redis 재시작으로 ZSet이 비었을 때, 커밋 뒤 ZADD가 실패했을 때,
 *       인덱스에서 꺼낸 뒤 체결 이벤트 발행 전에 프로세스가 죽었을 때.</li>
 *   <li>종결된 주문(취소 뒤 ZREM 실패 등)과 형식이 틀린 멤버를 뺀다.</li>
 * </ul>
 *
 * <p>순서가 중요하다: <b>인덱스를 먼저 읽고 DB를 나중에 읽는다.</b> 인덱스에 있는 멤버는 이미 커밋된 주문이므로, 그 뒤에 읽은 DB에
 * PENDING이 없으면 정말로 종결된 것이다. 반대 순서면 그 사이 새로 등록된 주문을 "DB에 없다"고 보고 지울 수 있다.
 *
 * <p>지금 체결 중인 주문을 다시 넣어 한 번 더 매칭되더라도, 체결 컨슈머가 PENDING이 아닌 주문을 건너뛰므로 두 번 체결되지 않는다.
 * DB를 읽은 뒤 취소된 주문을 다시 넣는 경우는 다음 재구축이 뺀다.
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
		try {
			Map<CurrencyCode, Set<String>> indexed = new EnumMap<>(CurrencyCode.class);
			for (CurrencyCode currency : CurrencyCode.values()) {
				if (currency != CurrencyCode.KRW) {
					indexed.put(currency, index.members(currency));
				}
			}

			Map<CurrencyCode, Map<IndexedOrder, BigDecimal>> pending = pendingByCurrency();

			int added = 0;
			int removed = 0;
			for (Map.Entry<CurrencyCode, Set<String>> entry : indexed.entrySet()) {
				CurrencyCode currency = entry.getKey();
				Map<IndexedOrder, BigDecimal> targetRates = pending.getOrDefault(currency, Map.of());
				index.addAll(currency, targetRates);

				Set<String> stale = new HashSet<>(entry.getValue());
				targetRates.keySet().forEach(order -> stale.remove(order.toMember()));
				index.removeMembers(currency, stale);
				added += targetRates.size();
				removed += stale.size();
			}
			log.debug("Limit order index resynced: {} pending, {} stale removed", added, removed);
		} catch (DataAccessException e) {
			log.warn("Failed to resync limit order index: {}", e.getMessage());
		}
	}

	private Map<CurrencyCode, Map<IndexedOrder, BigDecimal>> pendingByCurrency() {
		List<FxOrder> orders = fxOrderRepository.findAllByOrderTypeAndStatusOrderByIdAsc(OrderType.LIMIT,
				OrderStatus.PENDING);
		Map<CurrencyCode, Map<IndexedOrder, BigDecimal>> byCurrency = new EnumMap<>(CurrencyCode.class);
		for (FxOrder order : orders) {
			// LAZY 프록시의 id는 초기화 없이 읽힌다(트랜잭션 밖이어도 됨)
			byCurrency.computeIfAbsent(order.getTargetCurrency(), c -> new HashMap<>())
					.put(new IndexedOrder(order.getId(), order.getAccount().getId()), order.getTargetRate());
		}
		return byCurrency;
	}
}
