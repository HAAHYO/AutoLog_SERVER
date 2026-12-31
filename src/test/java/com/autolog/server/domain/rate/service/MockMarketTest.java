package com.autolog.server.domain.rate.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.autolog.server.global.money.CurrencyCode;
import com.autolog.server.global.money.FxRoundingPolicy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MockMarketTest {

	private static final Map<CurrencyCode, BigDecimal> START = Map.of(
			CurrencyCode.USD, new BigDecimal("1350.00"),
			CurrencyCode.JPY, new BigDecimal("905.12"));

	@Test
	void 같은_시드면_같은_시세_흐름이_나온다() {
		assertThat(ticks(new MockMarket(START, new BigDecimal("0.001"), new BigDecimal("0.05"), 42L), 50))
				.isEqualTo(ticks(new MockMarket(START, new BigDecimal("0.001"), new BigDecimal("0.05"), 42L), 50));
	}

	@Test
	void 시세는_시작_시세_범위_안에서_움직이고_자릿수를_지킨다() {
		// 변동성을 크게 줘서 경계에 자주 닿게 한다
		MockMarket market = new MockMarket(START, new BigDecimal("0.05"), new BigDecimal("0.05"), 7L);

		for (int i = 0; i < 5_000; i++) {
			BigDecimal rate = market.next(CurrencyCode.USD);
			assertThat(rate).isBetween(new BigDecimal("1282.50"), new BigDecimal("1417.50"));
			assertThat(rate.scale()).isEqualTo(2);
		}
	}

	@Test
	void 시작_시세의_자릿수가_8을_넘어도_틱은_환율_컬럼_자릿수를_지킨다() {
		MockMarket market = new MockMarket(Map.of(CurrencyCode.USD, new BigDecimal("1350.123456780")),
				new BigDecimal("0.001"), new BigDecimal("0.05"), 3L);

		for (int i = 0; i < 100; i++) {
			assertThat(FxRoundingPolicy.fitsRateColumn(market.next(CurrencyCode.USD))).isTrue();
		}
	}

	@Test
	void 시세가_움직인다() {
		MockMarket market = new MockMarket(START, new BigDecimal("0.001"), new BigDecimal("0.05"), 1L);

		assertThat(ticks(market, 20)).doesNotHaveDuplicates();
	}

	@Test
	void KRW는_시세_통화에서_뺀다() {
		Map<CurrencyCode, BigDecimal> withKrw = Map.of(CurrencyCode.KRW, BigDecimal.ONE, CurrencyCode.USD, new BigDecimal("1350.00"));

		assertThat(new MockMarket(withKrw, new BigDecimal("0.001"), new BigDecimal("0.05"), 1L).currencies())
				.containsExactly(CurrencyCode.USD);
	}

	@Test
	void 시작_시세가_없으면_시세_통화도_없다() {
		assertThat(new MockMarket(Map.of(), new BigDecimal("0.001"), new BigDecimal("0.05"), 1L).currencies()).isEmpty();
	}

	private static List<BigDecimal> ticks(MockMarket market, int count) {
		List<BigDecimal> rates = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			rates.add(market.next(CurrencyCode.USD));
		}
		return rates;
	}
}
