package com.autolog.server.domain.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.autolog.server.domain.ledger.service.LedgerReconciliationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 실제 MySQL 8에서 충전·시장가 매수를 실행한다. H2가 숨기는 차이(컬럼 타입, 길이)를 잡기 위한 테스트다.
 * Docker가 없으면 건너뛴다(로컬). CI(ubuntu-latest)에서는 실행된다.
 */
// create-drop이면 JVM 종료 시 이미 내려간 컨테이너에 DROP을 시도해 에러 로그가 남으므로 create만 한다.
@SpringBootTest(properties = {
		"spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
		"spring.jpa.hibernate.ddl-auto=create"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ExchangeMySqlIntegrationTest {

	@Container
	@ServiceConnection
	static MySQLContainer mysql = new MySQLContainer("mysql:8.0");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private LedgerReconciliationService reconciliationService;

	@Test
	void MySQL에서_충전과_시장가_매수가_성공하고_같은_키로_다시_보내면_저장된_응답을_돌려준다() throws Exception {
		deposit(1L, "dep-1", "200000").andExpect(status().isCreated());

		String first = marketBuy(1L, "buy-1", "USD", "136500")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.foreignAmount").value("99.37"))
				.andReturn().getResponse().getContentAsString();
		String replay = marketBuy(1L, "buy-1", "USD", "136500")
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();

		assertThat(replay).isEqualTo(first);
		assertThat(reconciliationService.verifyCurrencyBalances()).allSatisfy(b -> assertThat(b.balanced()).isTrue());
	}

	@Test
	void 시각_컬럼은_DATETIME_6이고_멱등성_응답_컬럼은_TEXT다() {
		assertThat(columnType("ledger_entries", "created_at")).isEqualTo("datetime(6)");
		assertThat(columnType("fx_orders", "executed_at")).isEqualTo("datetime(6)");
		assertThat(columnType("idempotency_keys", "response_body")).isEqualTo("text");
	}

	private String columnType(String table, String column) {
		return jdbcTemplate.queryForObject("""
				select column_type from information_schema.columns
				where table_schema = database() and table_name = ? and column_name = ?
				""", String.class, table, column);
	}

	private ResultActions deposit(long userId, String key, String amount) throws Exception {
		return mockMvc.perform(post("/api/v1/accounts/deposits")
				.header("X-User-Id", userId)
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"amount\":\"" + amount + "\"}"));
	}

	private ResultActions marketBuy(long userId, String key, String currency, String krwAmount) throws Exception {
		return mockMvc.perform(post("/api/v1/orders/market")
				.header("X-User-Id", userId)
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"targetCurrency\":\"" + currency + "\",\"krwAmount\":\"" + krwAmount + "\"}"));
	}
}
