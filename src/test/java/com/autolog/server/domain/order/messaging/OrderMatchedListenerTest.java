package com.autolog.server.domain.order.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.autolog.server.domain.order.facade.LimitOrderExecutionFacade;
import com.autolog.server.global.config.UnreadableMessageException;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OrderMatchedListenerTest {

	private final JsonMapper jsonMapper = JsonMapper.builder().build();
	private final LimitOrderExecutionFacade facade = mock(LimitOrderExecutionFacade.class);
	private final OrderMatchedListener listener = new OrderMatchedListener(facade, jsonMapper);
	private final OrderMatchedDltListener dltListener = new OrderMatchedDltListener(facade, jsonMapper);

	@Test
	void 메시지를_읽어_주문과_계좌로_체결을_요청한다() {
		OrderMatchedMessage message = new OrderMatchedMessage(UUID.randomUUID(), 1L, 10L, CurrencyCode.USD,
				new BigDecimal("1350.00"), Instant.parse("2026-12-31T00:00:00Z"), Instant.parse("2026-12-31T00:00:01Z"));

		listener.onMessage(jsonMapper.writeValueAsString(message));

		verify(facade).execute(1L, 10L);
		assertThat(OrderMatchedListener.read(jsonMapper, jsonMapper.writeValueAsString(message))).isEqualTo(message);
	}

	@Test
	void 읽을_수_없거나_주문_id가_없는_메시지는_재시도하지_않을_예외로_바꾼다() {
		assertThatThrownBy(() -> listener.onMessage("{not json")).isInstanceOf(UnreadableMessageException.class);
		assertThatThrownBy(() -> listener.onMessage("null")).isInstanceOf(UnreadableMessageException.class);
		assertThatThrownBy(() -> listener.onMessage("{\"accountId\":10}")).isInstanceOf(UnreadableMessageException.class);
		verify(facade, never()).execute(any(), any());
	}

	@Test
	void DLT에서는_읽을_수_없는_메시지를_버리고_읽을_수_있으면_FAILED로_보상한다() {
		dltListener.onMessage("{not json");
		verify(facade, never()).failAfterRetries(any(), any());

		dltListener.onMessage("{\"orderId\":1,\"accountId\":10}");
		verify(facade).failAfterRetries(1L, 10L);
	}
}
