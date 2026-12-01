package com.autolog.server.domain.rate.scheduler;

import com.autolog.server.domain.rate.service.RateSseService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RateSseHeartbeatScheduler {

	private final RateSseService rateSseService;

	@Scheduled(fixedRateString = "${fx.sse.heartbeat-interval:PT15S}")
	public void heartbeat() {
		rateSseService.sendHeartbeat();
	}
}
