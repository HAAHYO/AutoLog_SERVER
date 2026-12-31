package com.autolog.server.domain.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.autolog.server.domain.account.entity.AccountType;
import com.autolog.server.domain.account.repository.AccountRepository;
import com.autolog.server.global.money.CurrencyCode;
import com.jayway.jsonpath.JsonPath;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 지정가 주문 등록·조회·취소 API (H2, 매칭 꺼짐). 체결은 Redis·Kafka가 필요해서 LimitOrderPipelineIntegrationTest에서 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LimitOrderApiTest {

	private static final AtomicLong USER_SEQ = new AtomicLong(5000);

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private AccountRepository accountRepository;

	@Test
	void 등록하면_PENDING_주문이_생기고_KRW는_묶이지_않으며_외화_계좌도_미리_열린다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();

		limitBuy(userId, "limit-1", "USD", "100000", "1360.50")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.orderType").value("LIMIT"))
				.andExpect(jsonPath("$.status").value("PENDING"))
				.andExpect(jsonPath("$.targetRate").value("1360.50000000"))
				.andExpect(jsonPath("$.krwAmount").value("100000"))
				.andExpect(jsonPath("$.foreignAmount").doesNotExist())
				.andExpect(jsonPath("$.executedAt").doesNotExist())
				.andExpect(jsonPath("$.closedAt").doesNotExist());

		// hold 없음(Q6): 잔액이 없어도 등록된다
		assertThat(accountRepository.findByUserIdAndCurrencyAndType(userId, CurrencyCode.USD, AccountType.USER)).isPresent();
	}

	@Test
	void 같은_키와_본문으로_다시_등록하면_처음_응답을_돌려주고_주문은_하나다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();

		String first = limitBuy(userId, "limit-1", "USD", "100000", "1360.50").andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String second = limitBuy(userId, "limit-1", "USD", "100000", "1360.500").andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();

		assertThat(second).isEqualTo(first);
		orders(userId, null, null).andExpect(jsonPath("$.orders.length()").value(1));
	}

	@Test
	void 목표환율이_소수_8자리를_넘거나_0_이하면_400이다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();

		limitBuy(userId, "limit-1", "USD", "100000", "1360.123456789")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("C001"));
		limitBuy(userId, "limit-2", "USD", "100000", "0")
				.andExpect(status().isBadRequest());
		limitBuy(userId, "limit-3", "KRW", "100000", "1")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("O001"));
	}

	@Test
	void 목표환율에서도_받을_외화가_0이면_등록할_때_422로_거절한다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();

		// 10원 / 1360원 = 0.0073… USD → 0.00 (내림)
		limitBuy(userId, "limit-1", "USD", "10", "1360")
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("O002"));
		orders(userId, null, null).andExpect(jsonPath("$.orders.length()").value(0));
	}

	@Test
	void 조회해도_등록_응답과_같은_표기로_나간다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();
		String registered = limitBuy(userId, "limit-1", "USD", "100000", "1360.5").andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		long orderId = ((Number) JsonPath.read(registered, "$.orderId")).longValue();

		mockMvc.perform(get("/api/v1/orders/" + orderId).header("X-User-Id", userId))
				.andExpect(jsonPath("$.targetRate").value("1360.50000000"))
				.andExpect(jsonPath("$.krwAmount").value("100000"));
	}

	@Test
	void 취소하면_CANCELLED가_되고_다시_취소하면_409다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();
		long orderId = register(userId, "limit-1");

		cancel(userId, orderId)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CANCELLED"))
				.andExpect(jsonPath("$.closedAt").exists());
		cancel(userId, orderId)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("O003"));

		mockMvc.perform(get("/api/v1/orders/" + orderId).header("X-User-Id", userId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CANCELLED"));
	}

	@Test
	void 다른_사용자의_주문은_조회도_취소도_404다() throws Exception {
		long owner = USER_SEQ.incrementAndGet();
		long other = USER_SEQ.incrementAndGet();
		long orderId = register(owner, "limit-1");

		mockMvc.perform(get("/api/v1/orders/" + orderId).header("X-User-Id", other))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("O004"));
		cancel(other, orderId)
				.andExpect(status().isNotFound());
	}

	@Test
	void 목록은_최신순이고_cursor로_다음_페이지를_읽는다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();
		long first = register(userId, "limit-1");
		long second = register(userId, "limit-2");
		long third = register(userId, "limit-3");

		String page1 = orders(userId, null, 2)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.orders.length()").value(2))
				.andExpect(jsonPath("$.orders[0].orderId").value(third))
				.andExpect(jsonPath("$.orders[1].orderId").value(second))
				.andExpect(jsonPath("$.nextCursor").value(second))
				.andReturn().getResponse().getContentAsString();

		orders(userId, ((Number) JsonPath.read(page1, "$.nextCursor")).longValue(), 2)
				.andExpect(jsonPath("$.orders.length()").value(1))
				.andExpect(jsonPath("$.orders[0].orderId").value(first))
				.andExpect(jsonPath("$.nextCursor").doesNotExist());
	}

	@Test
	void 페이지_크기가_범위를_벗어나거나_숫자가_아니면_400이다() throws Exception {
		long userId = USER_SEQ.incrementAndGet();

		orders(userId, null, 0).andExpect(status().isBadRequest());
		orders(userId, null, 101).andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/v1/orders").param("size", "abc").header("X-User-Id", userId))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("C001"));
	}

	private long register(long userId, String key) throws Exception {
		String body = limitBuy(userId, key, "USD", "100000", "1300").andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return ((Number) JsonPath.read(body, "$.orderId")).longValue();
	}

	private ResultActions limitBuy(long userId, String key, String currency, String krwAmount, String targetRate)
			throws Exception {
		return mockMvc.perform(post("/api/v1/orders/limit")
				.header("X-User-Id", userId)
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"targetCurrency\":\"" + currency + "\",\"krwAmount\":\"" + krwAmount
						+ "\",\"targetRate\":\"" + targetRate + "\"}"));
	}

	private ResultActions cancel(long userId, long orderId) throws Exception {
		return mockMvc.perform(post("/api/v1/orders/" + orderId + "/cancel").header("X-User-Id", userId));
	}

	private ResultActions orders(long userId, Long cursor, Integer size) throws Exception {
		var request = get("/api/v1/orders").header("X-User-Id", userId);
		if (cursor != null) {
			request.param("cursor", cursor.toString());
		}
		if (size != null) {
			request.param("size", size.toString());
		}
		return mockMvc.perform(request);
	}
}
