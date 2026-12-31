package com.autolog.server.domain.order.facade;

import com.autolog.server.domain.order.service.LimitOrderExecutionService;
import com.autolog.server.domain.order.service.LimitOrderExecutionService.Outcome;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import com.autolog.server.global.lock.AccountLock;
import java.util.EnumSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 지정가 체결: 출금 계좌 락(트랜잭션 바깥) → 체결 트랜잭션(커밋) → 락 해제.
 *
 * <p>실패 분류 (kafka-redis-pipeline)
 * <ul>
 *   <li>비즈니스 실패(잔액 부족 등): 재시도해도 같으므로 바로 FAILED로 기록한다(같은 락 안, 새 트랜잭션).</li>
 *   <li>그 밖의 예외(시세 없음, 락 대기 초과, {@code @Version} 충돌, DB 오류): 그대로 던져 컨슈머가 재시도하게 한다.
 *       재시도를 다 쓰면 인프라 원인은 PENDING으로 두고(재구축이 다시 넣음), 그 밖은 DLT로 가서 DLT 컨슈머가
 *       {@link #failAfterRetries}로 FAILED를 남긴다({@code OrderMatchedRecoverer}, PRODUCT Q13).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class LimitOrderExecutionFacade {

	/** 체결 시점에 고객 상태 때문에 실패한 것. 재시도하지 않는다. */
	private static final Set<ErrorCode> BUSINESS_FAILURES = EnumSet.of(
			ErrorCode.INSUFFICIENT_BALANCE,
			ErrorCode.BALANCE_LIMIT_EXCEEDED,
			ErrorCode.ORDER_AMOUNT_TOO_SMALL);

	static final String RETRY_EXHAUSTED = "EXECUTION_RETRY_EXHAUSTED";

	private final AccountLock accountLock;
	private final LimitOrderExecutionService executionService;

	public Outcome execute(Long orderId, Long accountId) {
		return accountLock.executeWithLock(accountId, () -> {
			try {
				return executionService.execute(orderId, accountId);
			} catch (BusinessException e) {
				if (BUSINESS_FAILURES.contains(e.getErrorCode())) {
					return executionService.fail(orderId, e.getErrorCode().name());
				}
				throw e;
			}
		});
	}

	/** 재시도를 다 쓴 체결 요청의 보상 처리. 그 사이 다른 경로로 체결됐으면 덮어쓰지 않는다. */
	public Outcome failAfterRetries(Long orderId, Long accountId) {
		return accountLock.executeWithLock(accountId, () -> executionService.fail(orderId, RETRY_EXHAUSTED));
	}
}
