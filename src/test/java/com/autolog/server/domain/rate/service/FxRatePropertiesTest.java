package com.autolog.server.domain.rate.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 체결 기록 컬럼에 반올림 없이 들어가지 않는 설정값은 앱 시작 때 거부한다 (#21). */
class FxRatePropertiesTest {

	@Test
	void 기본_설정과_같은_값은_받아들인다() {
		assertThatCode(() -> properties(Map.of(CurrencyCode.USD, new BigDecimal("1350.00")),
				Map.of(CurrencyCode.USD, new BigDecimal("0.0175")), new BigDecimal("0.8")))
				.doesNotThrowAnyException();
	}

	@Test
	void 기준율이_소수_8자리를_넘으면_거부한다() {
		assertThatThrownBy(() -> properties(Map.of(CurrencyCode.USD, new BigDecimal("1350.123456789")), Map.of(), null))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("base-rates.USD");
	}

	@Test
	void 스프레드율이_소수_6자리를_넘거나_1_이상이면_거부한다() {
		assertThatThrownBy(() -> properties(Map.of(), Map.of(CurrencyCode.USD, new BigDecimal("0.0175005")), null))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("spread-rates.USD");
		assertThatThrownBy(() -> properties(Map.of(), Map.of(CurrencyCode.USD, BigDecimal.ONE), null))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void 우대율이_소수_6자리를_넘거나_범위를_벗어나면_거부한다() {
		assertThatThrownBy(() -> properties(Map.of(), Map.of(), new BigDecimal("0.1234567")))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("default-preferential-rate");
		assertThatThrownBy(() -> properties(Map.of(), Map.of(), new BigDecimal("1.1")))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private static FxRateProperties properties(Map<CurrencyCode, BigDecimal> baseRates,
			Map<CurrencyCode, BigDecimal> spreadRates, BigDecimal preferentialRate) {
		return new FxRateProperties(baseRates, spreadRates, preferentialRate, null);
	}
}
