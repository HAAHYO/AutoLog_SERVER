package com.autolog.server.domain.rate.service;

import com.autolog.server.domain.rate.messaging.RateTickPublisher;
import com.autolog.server.global.money.CurrencyCode;
import java.time.Clock;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Mock Market 틱을 만들어 fx-rate-topic으로 발행한다({@code fx.mock-market.enabled=true}). */
@Service
@ConditionalOnProperty(prefix = "fx.mock-market", name = "enabled", havingValue = "true")
public class MockMarketService {

	public static final String SOURCE = "MOCK_MARKET";

	private final MockMarket mockMarket;
	private final RateTickPublisher publisher;
	private final Clock clock;

	public MockMarketService(FxRateProperties rateProperties, MockMarketProperties properties,
			RateTickPublisher publisher, Clock clock) {
		this.mockMarket = new MockMarket(rateProperties.baseRates(), properties.volatility(), properties.maxDeviation(),
				properties.seed());
		this.publisher = publisher;
		this.clock = clock;
	}

	public void publishTicks() {
		Instant now = Instant.now(clock);
		for (CurrencyCode currency : mockMarket.currencies()) {
			publisher.publish(new RateSnapshot(currency, mockMarket.next(currency), now, SOURCE));
		}
	}
}
