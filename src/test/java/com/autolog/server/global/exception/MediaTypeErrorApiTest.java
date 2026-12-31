package com.autolog.server.global.exception;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 콘텐츠 협상 실패가 catch-all(500)이 아니라 415/406으로 응답되는지 확인한다 (#20). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MediaTypeErrorApiTest {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void JSON이_아닌_Content_Type으로_보내면_415로_응답한다() throws Exception {
		mockMvc.perform(post("/api/v1/accounts/deposits")
						.header("X-User-Id", 9001).header("Idempotency-Key", "media-1")
						.contentType(MediaType.TEXT_PLAIN).content("{\"amount\":\"1000\"}"))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(header().string("Accept", containsString(MediaType.APPLICATION_JSON_VALUE)))
				.andExpect(jsonPath("$.code").value("C005"));
	}

	@Test
	void Content_Type_없이_보내면_415로_응답한다() throws Exception {
		mockMvc.perform(post("/api/v1/orders/market")
						.header("X-User-Id", 9002).header("Idempotency-Key", "media-2")
						.content("{\"targetCurrency\":\"USD\",\"krwAmount\":\"10000\"}"))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(jsonPath("$.code").value("C005"));
	}

	@Test
	void 시세_스트림을_JSON으로_요청하면_본문_없이_406으로_응답한다() throws Exception {
		mockMvc.perform(get("/api/v1/rates/stream").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isNotAcceptable())
				.andExpect(content().string(""));
	}
}
