package com.autolog.server.global.config;

import com.autolog.server.global.money.CurrencyCode;

/** Redis 키. 키 형식은 여기에서만 정의한다 (docs/DOMAIN-MODEL.md "Redis 키 설계"). */
public final class RedisKeys {

	private RedisKeys() {
	}

	/** 통화의 최신 시세 Hash: baseRate, observedAtMicros, source */
	public static String latestRate(CurrencyCode currency) {
		return "fx:rate:" + currency.name();
	}

	/** 계좌 단위 분산 락 (Redisson) */
	public static String accountLock(Long accountId) {
		return "lock:account:" + accountId;
	}
}
