package com.autolog.server.domain.order.repository;

import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.entity.OrderType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FxOrderRepository extends JpaRepository<FxOrder, Long> {

	Optional<FxOrder> findByIdAndUserId(Long id, Long userId);

	/** 내 주문 첫 페이지 (최신순) */
	List<FxOrder> findAllByUserIdOrderByIdDesc(Long userId, Limit limit);

	/** 내 주문 다음 페이지: cursor(직전 페이지 마지막 id)보다 오래된 주문 (최신순) */
	List<FxOrder> findAllByUserIdAndIdLessThanOrderByIdDesc(Long userId, Long cursor, Limit limit);

	/** 매칭 인덱스(ZSet) 재구축용 */
	List<FxOrder> findAllByOrderTypeAndStatusOrderByIdAsc(OrderType orderType, OrderStatus status);
}
