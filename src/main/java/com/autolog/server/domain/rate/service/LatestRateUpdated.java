package com.autolog.server.domain.rate.service;

/**
 * Redis 최신 시세가 이 틱으로 바뀌었다는 애플리케이션 이벤트(동기). 지정가 매칭이 듣는다.
 * 여러 인스턴스 중 Redis 저장에 성공한 인스턴스만 발행하므로, 틱 하나는 한 인스턴스에서만 매칭된다.
 * rate 도메인이 order 도메인을 직접 알지 않도록 이벤트로 넘긴다.
 */
public record LatestRateUpdated(RateSnapshot snapshot) {
}
