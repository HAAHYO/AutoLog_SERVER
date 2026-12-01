package com.autolog.server.domain.rate.service;

import com.autolog.server.domain.rate.cache.LatestRateCache;
import com.autolog.server.domain.rate.dto.response.RateResponse;
import com.autolog.server.global.money.CurrencyCode;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 시세 SSE 구독 관리. 이벤트 이름은 {@code rate}, 데이터는 {@link RateResponse} JSON이다.
 *
 * <ul>
 *   <li>연결 직후 {@code :connected} 주석과 통화별 현재 시세를 한 번 보낸다.</li>
 *   <li>완료·타임아웃·오류가 나면 레지스트리에서 지운다(메모리 누수 방지).</li>
 *   <li>한 구독자에게 보내다 실패해도 그 구독자만 지우고 나머지에는 계속 보낸다.</li>
 *   <li>통화별로 마지막에 보낸 시세보다 과거이거나 같은 틱은 보내지 않는다(늦게 도착한 틱이 차트를 되돌리지 않게).</li>
 *   <li>틱·heartbeat 전송은 전용 스레드 하나가 한다. 느린 클라이언트가 Kafka 리스너를 막아 Redis 시세 갱신(체결)까지
 *       멈추는 일을 막기 위해서다. 대기열이 차면 가장 오래된 전송을 버린다. 느린 클라이언트는 여전히 다른 구독자의
 *       전송을 늦출 수 있다(구독자별 대기열은 동시 접속 목표를 k6로 잰 뒤 검토).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateSseService {

	public static final String EVENT_NAME = "rate";

	private static final int SEND_QUEUE_CAPACITY = 1_000;

	private final LatestRateCache latestRateCache;
	private final RateSseProperties properties;

	private final Set<SseEmitter> emitters = ConcurrentHashMap.newKeySet();
	private final Map<CurrencyCode, RateSnapshot> lastSent = new ConcurrentHashMap<>();
	private final ExecutorService sender = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
			new ArrayBlockingQueue<>(SEND_QUEUE_CAPACITY), RateSseService::newSenderThread,
			new ThreadPoolExecutor.DiscardOldestPolicy());

	public SseEmitter subscribe() {
		SseEmitter emitter = new SseEmitter(properties.timeout().toMillis());
		emitter.onCompletion(() -> emitters.remove(emitter));
		emitter.onTimeout(() -> {
			emitters.remove(emitter);
			emitter.complete();
		});
		emitter.onError(e -> emitters.remove(emitter));
		// 첫 시세가 오기 전에도 응답 헤더가 바로 나가도록(클라이언트가 연결을 확인하도록) 주석 이벤트를 먼저 보낸다.
		send(emitter, SseEmitter.event().comment("connected"));
		for (CurrencyCode currency : CurrencyCode.values()) {
			if (currency != CurrencyCode.KRW) {
				currentRate(currency).ifPresent(snapshot -> send(emitter, rateEvent(snapshot)));
			}
		}
		// 현재 시세를 보낸 뒤에 등록한다. 먼저 등록하면 그 사이 브로드캐스트된 새 틱 뒤에 옛 현재 시세가 도착할 수 있다.
		// 이 순서에서는 최악의 경우 그 사이의 틱 하나를 놓치고 다음 틱을 받는다.
		emitters.add(emitter);
		return emitter;
	}

	/** @return 보냈으면 true, 이미 보낸 것보다 과거이거나 같은 틱이라 버렸으면 false */
	public boolean broadcastIfNewer(RateSnapshot snapshot) {
		AtomicBoolean newer = new AtomicBoolean();
		lastSent.compute(snapshot.currency(), (currency, previous) -> {
			if (snapshot.isNewerThan(previous)) {
				newer.set(true);
				return snapshot;
			}
			return previous;
		});
		if (newer.get()) {
			sender.execute(() -> emitters.forEach(emitter -> send(emitter, rateEvent(snapshot))));
		}
		return newer.get();
	}

	public void sendHeartbeat() {
		sender.execute(() -> emitters.forEach(emitter -> send(emitter, SseEmitter.event().comment("heartbeat"))));
	}

	@PreDestroy
	void shutdown() {
		sender.shutdownNow();
	}

	int subscriberCount() {
		return emitters.size();
	}

	/** 이 인스턴스가 마지막으로 보낸 시세, 없으면(막 시작한 인스턴스) Redis 최신 시세 */
	private Optional<RateSnapshot> currentRate(CurrencyCode currency) {
		RateSnapshot sent = lastSent.get(currency);
		if (sent != null) {
			return Optional.of(sent);
		}
		try {
			return latestRateCache.find(currency);
		} catch (DataAccessException e) {
			log.warn("Failed to read latest rate for new subscriber: {} - {}", currency, e.getMessage());
			return Optional.empty();
		}
	}

	private static Thread newSenderThread(Runnable runnable) {
		Thread thread = new Thread(runnable, "rate-sse-sender");
		thread.setDaemon(true);
		return thread;
	}

	private static SseEmitter.SseEventBuilder rateEvent(RateSnapshot snapshot) {
		return SseEmitter.event().name(EVENT_NAME).data(RateResponse.from(snapshot), MediaType.APPLICATION_JSON);
	}

	private void send(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
		try {
			emitter.send(event);
		} catch (IOException | IllegalStateException e) {
			// 끊긴 연결. 서블릿 컨테이너가 정리하므로 레지스트리에서만 지운다.
			emitters.remove(emitter);
		}
	}
}
