package com.autolog.server.domain.rate.service;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.global.money.CurrencyCode;
import com.autolog.server.global.money.FxRoundingPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 수신한 시세 틱을 Redis 최신 시세에 반영하고 SSE 구독자에게 보낸다.
 *
 * <p>Redis 저장과 SSE 전송은 따로 순서를 판단한다. 인스턴스가 여럿이면 Redis에는 가장 먼저 도착한 인스턴스만
 * 저장에 성공하지만, SSE는 인스턴스마다 자기 구독자에게 보내야 하기 때문이다.
 *
 * <p>Redis 최신 시세를 실제로 바꾼 틱만 {@link LatestRateUpdated}로 알린다(지정가 매칭). 늦게 도착한 과거 틱으로는 매칭하지 않는다.
 *
 * <p>관측 시각이 미래인 틱은 버린다. 한 번 저장되면 그 시각까지 정상 틱이 모두 "과거"로 거부되고,
 * 나이가 음수라 신선도 검사도 통과하기 때문이다. 시계 오차는 {@link #MAX_CLOCK_SKEW}까지 허용한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateStreamService {

	static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(5);

	private final LatestRateCache latestRateCache;
	private final RateSseService rateSseService;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	public void onTick(RateSnapshot snapshot) {
		if (!isValid(snapshot)) {
			log.warn("Dropped invalid rate tick: {}", snapshot);
			return;
		}
		boolean saved = false;
		try {
			saved = latestRateCache.saveIfNewer(snapshot);
		} catch (DataAccessException e) {
			// Redis 장애여도 SSE 전송은 계속한다. 체결은 RedisRateProvider가 시세 없음(503)으로 막는다.
			log.warn("Failed to save latest rate: {} - {}", snapshot.currency(), e.getMessage());
		}
		// SSE 전송(전용 스레드에 넘기기만 함)을 매칭보다 먼저 한다. 매칭이 Kafka 발행으로 늦어져도 차트 시세는 밀리지 않는다
		rateSseService.broadcastIfNewer(snapshot);
		if (saved) {
			// 리스너(지정가 매칭)는 자기 예외를 직접 처리한다
			eventPublisher.publishEvent(new LatestRateUpdated(snapshot));
		}
	}

	private boolean isValid(RateSnapshot snapshot) {
		return snapshot.currency() != null
				&& snapshot.currency() != CurrencyCode.KRW
				&& snapshot.baseRate() != null
				&& snapshot.baseRate().signum() > 0
				// 체결 기록(fx_orders.base_rate)에 반올림 없이 남길 수 있는 값만 받는다(#21)
				&& FxRoundingPolicy.fitsRateColumn(snapshot.baseRate())
				&& snapshot.observedAt() != null
				&& !snapshot.observedAt().isAfter(Instant.now(clock).plus(MAX_CLOCK_SKEW))
				&& snapshot.source() != null;
	}
}
