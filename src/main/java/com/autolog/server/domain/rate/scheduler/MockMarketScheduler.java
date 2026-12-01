package com.autolog.server.domain.rate.scheduler;

import com.autolog.server.domain.rate.service.MockMarketService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** fx.mock-market.interval마다 Mock Market 틱을 발행한다. 인스턴스가 여럿이면 중복 발행되므로 단일 인스턴스 전제. */
@Component
@ConditionalOnProperty(prefix = "fx.mock-market", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class MockMarketScheduler {

	private final MockMarketService mockMarketService;

	@Scheduled(fixedRateString = "${fx.mock-market.interval:PT1S}")
	public void tick() {
		mockMarketService.publishTicks();
	}
}
