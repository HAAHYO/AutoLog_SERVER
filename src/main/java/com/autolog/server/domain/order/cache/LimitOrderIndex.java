package com.autolog.server.domain.order.cache;

import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 지정가 매수 주문의 매칭 인덱스 (Redis ZSet {@code fx:orders:buy:{CUR}}, member = {@link IndexedOrder}, score = 목표환율).
 *
 * <p>캐시이자 후보 인덱스일 뿐이고 진실의 원천은 DB(fx_orders)다. 인덱스에 남은 종결 주문은 체결 컨슈머가 PENDING이 아니라서
 * 건너뛰고, 인덱스에서 빠진 PENDING 주문은 주기적인 재구축({@code LimitOrderIndexResync})이 다시 넣는다.
 */
public interface LimitOrderIndex {

	void add(IndexedOrder order, CurrencyCode currency, BigDecimal targetRate);

	void remove(IndexedOrder order, CurrencyCode currency);

	/** 재구축용: 지금 들어 있는 멤버 문자열 전부(형식이 틀린 것 포함) */
	Set<String> members(CurrencyCode currency);

	/** 재구축용: 한 번에 넣는다(이미 있으면 score만 덮어씀) */
	void addAll(CurrencyCode currency, Map<IndexedOrder, BigDecimal> targetRates);

	/** 재구축용: 멤버 문자열로 한 번에 뺀다 */
	void removeMembers(CurrencyCode currency, Collection<String> members);

	/**
	 * 목표환율이 {@code appliedRate} 이상인 매수 주문을 최대 {@code limit}개 꺼낸다(조회와 제거가 원자적).
	 * 여러 인스턴스가 같은 틱으로 동시에 불러도 한 주문은 한 곳에만 돌아간다.
	 *
	 * <p>score는 double이지만, {@code BigDecimal → double} 변환이 단조(크기 순서를 뒤집지 않음)라서
	 * 목표환율 ≥ 적용환율인 주문은 빠짐없이 나온다. 같은 double로 반올림되어 목표환율 &lt; 적용환율인 주문이 섞일 수 있으므로,
	 * 최종 판정은 체결할 때 BigDecimal로 다시 한다.
	 *
	 * @return 꺼낸 주문 (score 오름차순)
	 */
	List<IndexedOrder> pollReachable(CurrencyCode currency, BigDecimal appliedRate, int limit);
}
