package com.autolog.server.domain.order.messaging;

import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import java.util.EnumSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * 재시도를 다 쓴 체결 요청의 마지막 처리 (PRODUCT Q13).
 *
 * <ul>
 *   <li><b>인프라 원인</b>(계좌 락 대기 초과·락 저장소 장애, {@code @Version}·DB 락 충돌, DB 접속·일시 오류): 우리 쪽 문제로
 *       고객 주문을 FAILED로 만들지 않는다. DLT로 보내지 않고 버리면 주문은 DB에 PENDING으로 남고, 이미 인덱스에서 꺼냈으므로
 *       인덱스 재구축({@code LimitOrderIndexResync})이 다시 넣어 다음 매칭을 기다린다.</li>
 *   <li><b>그 밖</b>(입금 계좌 없음 같은 버그, 읽을 수 없는 메시지): DLT로 보내 FAILED로 남긴다
 *       ({@link OrderMatchedDltListener}). 원인이 사라지지 않아 다시 매칭해도 같은 실패를 반복하기 때문이다.</li>
 * </ul>
 */
@Slf4j
public class OrderMatchedRecoverer implements ConsumerRecordRecoverer {

	private static final Set<ErrorCode> INFRA_ERROR_CODES = EnumSet.of(
			ErrorCode.ACCOUNT_LOCK_TIMEOUT,
			ErrorCode.ACCOUNT_LOCK_UNAVAILABLE,
			ErrorCode.RATE_UNAVAILABLE);

	private static final Set<Class<? extends Throwable>> INFRA_EXCEPTIONS = Set.of(
			OptimisticLockingFailureException.class,
			PessimisticLockingFailureException.class,
			TransientDataAccessException.class,
			RecoverableDataAccessException.class,
			DataAccessResourceFailureException.class,
			CannotCreateTransactionException.class);

	private final ConsumerRecordRecoverer deadLetter;

	public OrderMatchedRecoverer(ConsumerRecordRecoverer deadLetter) {
		this.deadLetter = deadLetter;
	}

	@Override
	public void accept(ConsumerRecord<?, ?> record, Exception exception) {
		if (isInfraFailure(exception)) {
			log.warn("Left order PENDING after retries (infra failure, resync will re-index): key={} - {}",
					record.key(), rootMessage(exception));
			return;
		}
		deadLetter.accept(record, exception);
	}

	/** 리스너 예외는 ListenerExecutionFailedException 등으로 감싸여 오므로 원인 사슬 전체를 본다. */
	static boolean isInfraFailure(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof BusinessException business && INFRA_ERROR_CODES.contains(business.getErrorCode())) {
				return true;
			}
			for (Class<? extends Throwable> type : INFRA_EXCEPTIONS) {
				if (type.isInstance(cause)) {
					return true;
				}
			}
			if (cause.getCause() == cause) {
				break;
			}
		}
		return false;
	}

	private static String rootMessage(Throwable exception) {
		Throwable root = exception;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		return root.getClass().getSimpleName() + ": " + root.getMessage();
	}
}
