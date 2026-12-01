package com.autolog.server.domain.rate.service;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.global.money.CurrencyCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 수신한 시세 틱을 Redis 최신 시세에 반영하고 SSE 구독자에게 보낸다.
 *
 * <p>Redis 저장과 SSE 전송은 따로 순서를 판단한다. 인스턴스가 여럿이면 Redis에는 가장 먼저 도착한 인스턴스만
 * 저장에 성공하지만, SSE는 인스턴스마다 자기 구독자에게 보내야 하기 때문이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateStreamService {

	private final LatestRateCache latestRateCache;
	private final RateSseService rateSseService;

	public void onTick(RateSnapshot snapshot) {
		if (!isValid(snapshot)) {
			log.warn("Dropped invalid rate tick: {}", snapshot);
			return;
		}
		try {
			latestRateCache.saveIfNewer(snapshot);
		} catch (DataAccessException e) {
			// Redis 장애여도 SSE 전송은 계속한다. 체결은 RedisRateProvider가 시세 없음(503)으로 막는다.
			log.warn("Failed to save latest rate: {} - {}", snapshot.currency(), e.getMessage());
		}
		rateSseService.broadcastIfNewer(snapshot);
	}

	private static boolean isValid(RateSnapshot snapshot) {
		return snapshot.currency() != null
				&& snapshot.currency() != CurrencyCode.KRW
				&& snapshot.baseRate() != null
				&& snapshot.baseRate().signum() > 0
				&& snapshot.observedAt() != null
				&& snapshot.source() != null;
	}
}
