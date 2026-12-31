package com.autolog.server.domain.order.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.autolog.server.global.config.UnreadableMessageException;
import com.autolog.server.global.exception.BusinessException;
import com.autolog.server.global.exception.ErrorCode;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

class OrderMatchedRecovererTest {

	private final ConsumerRecordRecoverer deadLetter = mock(ConsumerRecordRecoverer.class);
	private final OrderMatchedRecoverer recoverer = new OrderMatchedRecoverer(deadLetter);
	private final ConsumerRecord<String, String> record = new ConsumerRecord<>("fx-order-matched", 0, 0L, "10", "{}");

	static Exception[] infraFailures() {
		return new Exception[] {
				new BusinessException(ErrorCode.ACCOUNT_LOCK_TIMEOUT),
				new BusinessException(ErrorCode.ACCOUNT_LOCK_UNAVAILABLE),
				new ObjectOptimisticLockingFailureException("FxOrder", 1L),
				new CannotAcquireLockException("Deadlock found"),
				new DataAccessResourceFailureException("Communications link failure"),
				new CannotCreateTransactionException("Could not open JPA EntityManager")
		};
	}

	static Exception[] otherFailures() {
		return new Exception[] {
				new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND),
				new BusinessException(ErrorCode.LEDGER_UNBALANCED),
				new UnreadableMessageException("bad", null),
				new IllegalStateException("bug")
		};
	}

	@ParameterizedTest
	@MethodSource("infraFailures")
	void 인프라_원인이면_DLT로_보내지_않고_PENDING으로_둔다(Exception cause) {
		recoverer.accept(record, wrapped(cause));

		verify(deadLetter, never()).accept(any(), any());
	}

	@ParameterizedTest
	@MethodSource("otherFailures")
	void 그_밖의_원인이면_DLT로_보내_FAILED로_남긴다(Exception cause) {
		Exception exception = wrapped(cause);

		recoverer.accept(record, exception);

		verify(deadLetter).accept(record, exception);
	}

	/** 컨테이너는 리스너 예외를 감싸서 넘긴다 */
	private static Exception wrapped(Exception cause) {
		return new ListenerExecutionFailedException("Listener failed", cause);
	}
}
