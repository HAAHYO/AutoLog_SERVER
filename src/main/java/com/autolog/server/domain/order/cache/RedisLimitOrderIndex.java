package com.autolog.server.domain.order.cache;

import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Redis ZSet 매칭 인덱스 ({@code fx.matching.enabled=true}, 기본). */
@Component
@ConditionalOnProperty(prefix = "fx.matching", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class RedisLimitOrderIndex implements LimitOrderIndex {

	/** 후보 조회와 제거를 한 번에 해서, 같은 주문을 두 인스턴스가 함께 꺼내지 않게 한다. */
	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> POLL_REACHABLE = RedisScript.of("""
			local members = redis.call('ZRANGEBYSCORE', KEYS[1], ARGV[1], '+inf', 'LIMIT', 0, tonumber(ARGV[2]))
			if #members > 0 then
				redis.call('ZREM', KEYS[1], unpack(members))
			end
			return members
			""", List.class);

	private final StringRedisTemplate redisTemplate;

	@Override
	public void add(IndexedOrder order, CurrencyCode currency, BigDecimal targetRate) {
		redisTemplate.opsForZSet().add(RedisKeys.buyOrders(currency), order.toMember(), targetRate.doubleValue());
	}

	@Override
	public void remove(IndexedOrder order, CurrencyCode currency) {
		redisTemplate.opsForZSet().remove(RedisKeys.buyOrders(currency), order.toMember());
	}

	@Override
	@SuppressWarnings("unchecked")
	public List<IndexedOrder> pollReachable(CurrencyCode currency, BigDecimal appliedRate, int limit) {
		List<String> members = redisTemplate.execute(POLL_REACHABLE, List.of(RedisKeys.buyOrders(currency)),
				// Double.toString은 같은 double로 정확히 되읽히는 표기를 준다(ZADD가 저장한 score와 같은 기준으로 비교)
				Double.toString(appliedRate.doubleValue()), String.valueOf(limit));
		return members == null ? List.of() : members.stream().map(IndexedOrder::fromMember).toList();
	}
}
