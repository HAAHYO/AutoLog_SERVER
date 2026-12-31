package com.autolog.server.domain.order.cache;

import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 매칭을 끈 환경({@code fx.matching.enabled=false}: H2 테스트, no-infra)의 인덱스. 아무것도 저장하지 않으므로
 * 지정가 주문은 등록·조회·취소만 되고 체결되지 않는다.
 */
@Component
@ConditionalOnProperty(prefix = "fx.matching", name = "enabled", havingValue = "false")
public class NoOpLimitOrderIndex implements LimitOrderIndex {

	@Override
	public void add(IndexedOrder order, CurrencyCode currency, BigDecimal targetRate) {
	}

	@Override
	public void remove(IndexedOrder order, CurrencyCode currency) {
	}

	@Override
	public Set<String> members(CurrencyCode currency) {
		return Set.of();
	}

	@Override
	public void addAll(CurrencyCode currency, Map<IndexedOrder, BigDecimal> targetRates) {
	}

	@Override
	public void removeMembers(CurrencyCode currency, Collection<String> members) {
	}

	@Override
	public List<IndexedOrder> pollReachable(CurrencyCode currency, BigDecimal appliedRate, int limit) {
		return List.of();
	}
}
