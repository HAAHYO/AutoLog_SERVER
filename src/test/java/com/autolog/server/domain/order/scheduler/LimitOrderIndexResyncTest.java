package com.autolog.server.domain.order.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.autolog.server.domain.account.entity.Account;
import com.autolog.server.domain.order.cache.IndexedOrder;
import com.autolog.server.domain.order.cache.LimitOrderIndex;
import com.autolog.server.domain.order.entity.FxOrder;
import com.autolog.server.domain.order.entity.OrderStatus;
import com.autolog.server.domain.order.entity.OrderType;
import com.autolog.server.domain.order.repository.FxOrderRepository;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.util.ReflectionTestUtils;

class LimitOrderIndexResyncTest {

	private final FxOrderRepository repository = mock(FxOrderRepository.class);
	private final LimitOrderIndex index = mock(LimitOrderIndex.class);
	private final LimitOrderIndexResync resync = new LimitOrderIndexResync(repository, index);

	@Test
	void PENDING_주문은_넣고_DB에_PENDING이_아닌_멤버와_틀린_멤버는_뺀다() {
		given(index.members(any())).willReturn(Set.of());
		given(index.members(CurrencyCode.USD)).willReturn(Set.of("1:10", "2:10", "garbage"));
		given(repository.findAllByOrderTypeAndStatusOrderByIdAsc(OrderType.LIMIT, OrderStatus.PENDING))
				.willReturn(List.of(order(1L, 10L, "1360"), order(3L, 10L, "1300")));

		resync.resync();

		verify(index).addAll(CurrencyCode.USD, Map.of(
				new IndexedOrder(1L, 10L), new BigDecimal("1360"),
				new IndexedOrder(3L, 10L), new BigDecimal("1300")));
		verify(index).removeMembers(eq(CurrencyCode.USD),
				argThat(members -> Set.copyOf(members).equals(Set.of("2:10", "garbage"))));
		verify(index).addAll(CurrencyCode.JPY, Map.of());
	}

	@Test
	void 인덱스를_먼저_읽고_DB를_나중에_읽는다() {
		given(index.members(any())).willReturn(Set.of());
		given(repository.findAllByOrderTypeAndStatusOrderByIdAsc(OrderType.LIMIT, OrderStatus.PENDING)).willReturn(List.of());

		resync.resync();

		InOrder order = inOrder(index, repository);
		order.verify(index).members(CurrencyCode.USD);
		order.verify(repository).findAllByOrderTypeAndStatusOrderByIdAsc(OrderType.LIMIT, OrderStatus.PENDING);
		order.verify(index).addAll(any(), any());
	}

	@Test
	void Redis가_실패해도_예외를_밖으로_던지지_않는다() {
		given(index.members(any())).willThrow(new RedisConnectionFailureException("down"));

		resync.resync();
	}

	private static FxOrder order(long orderId, long accountId, String targetRate) {
		Account account = Account.openUserAccount(1L, CurrencyCode.KRW);
		ReflectionTestUtils.setField(account, "id", accountId);
		FxOrder order = FxOrder.limitBuy(1L, account, CurrencyCode.USD, new BigDecimal(targetRate), new BigDecimal("100000"));
		ReflectionTestUtils.setField(order, "id", orderId);
		return order;
	}
}
