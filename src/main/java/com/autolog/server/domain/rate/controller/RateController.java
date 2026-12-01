package com.autolog.server.domain.rate.controller;

import com.autolog.server.domain.rate.service.RateSseService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/rates")
@RequiredArgsConstructor
public class RateController {

	private final RateSseService rateSseService;

	/** 실시간 시세 스트림 (SSE). 이벤트 이름 {@code rate}, 데이터 {@code RateResponse}. */
	@GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public ResponseEntity<SseEmitter> stream() {
		return ResponseEntity.ok(rateSseService.subscribe());
	}
}
