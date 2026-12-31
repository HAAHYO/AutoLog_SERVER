package com.autolog.server.domain.order.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IndexedOrderTest {

	@Test
	void 멤버_문자열로_바꿨다가_되읽는다() {
		IndexedOrder order = new IndexedOrder(12L, 345L);

		assertThat(order.toMember()).isEqualTo("12:345");
		assertThat(IndexedOrder.fromMember("12:345")).contains(order);
	}

	@Test
	void 옛_형식이나_틀린_멤버는_비어_있다() {
		assertThat(IndexedOrder.fromMember("12")).isEmpty();
		assertThat(IndexedOrder.fromMember(":345")).isEmpty();
		assertThat(IndexedOrder.fromMember("12:")).isEmpty();
		assertThat(IndexedOrder.fromMember("a:b")).isEmpty();
	}
}
