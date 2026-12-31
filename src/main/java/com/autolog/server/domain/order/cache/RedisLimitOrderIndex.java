package com.autolog.server.domain.order.cache;

import com.autolog.server.global.config.RedisKeys;
import com.autolog.server.global.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Redis ZSet 매칭 인덱스 ({@code fx.matching.enabled=true}, 기본). */
@Slf4j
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
	public Set<String> members(CurrencyCode currency) {
		Set<String> members = redisTemplate.opsForZSet().range(RedisKeys.buyOrders(currency), 0, -1);
		return members == null ? Set.of() : members;
	}

	@Override
	public void addAll(CurrencyCode currency, Map<IndexedOrder, BigDecimal> targetRates) {
		if (targetRates.isEmpty()) {
			return;
		}
		Set<ZSetOperations.TypedTuple<String>> tuples = targetRates.entrySet().stream()
				.map(e -> ZSetOperations.TypedTuple.of(e.getKey().toMember(), e.getValue().doubleValue()))
				.collect(Collectors.toSet());
		redisTemplate.opsForZSet().add(RedisKeys.buyOrders(currency), tuples);
	}

	@Override
	public void removeMembers(CurrencyCode currency, Collection<String> members) {
		if (members.isEmpty()) {
			return;
		}
		redisTemplate.opsForZSet().remove(RedisKeys.buyOrders(currency), members.toArray());
	}

	@Override
	@SuppressWarnings("unchecked")
	public List<IndexedOrder> pollReachable(CurrencyCode currency, BigDecimal appliedRate, int limit) {
		List<String> members = redisTemplate.execute(POLL_REACHABLE, List.of(RedisKeys.buyOrders(currency)),
				// Double.toString은 같은 double로 정확히 되읽히는 표기를 준다(ZADD가 저장한 score와 같은 기준으로 비교)
				Double.toString(appliedRate.doubleValue()), String.valueOf(limit));
		if (members == null) {
			return List.of();
		}
		return members.stream()
				.map(member -> IndexedOrder.fromMember(member).or(() -> {
					// 이미 ZREM으로 빠졌다. DB에 PENDING이면 재구축이 새 형식으로 다시 넣는다
					log.warn("Dropped malformed limit order index member: {} - {}", currency, member);
					return Optional.empty();
				}))
				.flatMap(Optional::stream)
				.toList();
	}
}
