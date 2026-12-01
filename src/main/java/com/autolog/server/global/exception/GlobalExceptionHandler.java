package com.autolog.server.global.exception;

import com.autolog.server.global.web.RequestHeaders;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

	@ExceptionHandler(BusinessException.class)
	public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException e) {
		ErrorCode errorCode = e.getErrorCode();
		if (errorCode.getStatus().is5xxServerError()) {
			// 5xx는 내부 불변식 위반(버그)이므로 상세 메시지는 로그에만 남기고 응답에는 기본 메시지만 준다.
			log.error("Business invariant violated: {} - {}", errorCode.getCode(), e.getMessage(), e);
			return respond(errorCode);
		}
		return respond(errorCode, e.getMessage());
	}

	/**
	 * 같은 계좌를 동시에 갱신해 낙관적 락(@Version) 충돌이나 락 대기 실패·데드락이 난 경우.
	 * 비즈니스 실패가 아니라 재시도하면 성공할 수 있는 실패이므로 409로 응답한다.
	 */
	@ExceptionHandler({OptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
	public ResponseEntity<ErrorResponse> handleConcurrentUpdate(RuntimeException e) {
		log.warn("Concurrent update conflict: {}", e.getMessage());
		return respond(ErrorCode.CONCURRENT_UPDATE);
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ErrorResponse> handleValidationException(MethodArgumentNotValidException e) {
		return respond(ErrorCode.INVALID_INPUT, e.getBindingResult());
	}

	/** 필수 헤더 누락. Idempotency-Key는 전용 코드로 구분한다. */
	@ExceptionHandler(MissingRequestHeaderException.class)
	public ResponseEntity<ErrorResponse> handleMissingHeader(MissingRequestHeaderException e) {
		ErrorCode errorCode = RequestHeaders.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())
				? ErrorCode.IDEMPOTENCY_KEY_MISSING
				: ErrorCode.INVALID_INPUT;
		return respond(errorCode);
	}

	/** JSON 문법 오류, 알 수 없는 enum 값, 숫자로 읽을 수 없는 금액 등. */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException e) {
		return respond(ErrorCode.INVALID_INPUT, "요청 본문을 읽을 수 없습니다.");
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
		return respond(ErrorCode.METHOD_NOT_ALLOWED);
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ErrorResponse> handleNoResourceFound(NoResourceFoundException e) {
		return respond(ErrorCode.RESOURCE_NOT_FOUND);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ErrorResponse> handleException(Exception e) {
		log.error("Unhandled exception", e);
		return respond(ErrorCode.INTERNAL_SERVER_ERROR);
	}

	private static ResponseEntity<ErrorResponse> respond(ErrorCode errorCode) {
		return ResponseEntity.status(errorCode.getStatus()).body(ErrorResponse.of(errorCode));
	}

	private static ResponseEntity<ErrorResponse> respond(ErrorCode errorCode, String message) {
		return ResponseEntity.status(errorCode.getStatus()).body(ErrorResponse.of(errorCode, message));
	}

	private static ResponseEntity<ErrorResponse> respond(ErrorCode errorCode, BindingResult bindingResult) {
		return ResponseEntity.status(errorCode.getStatus()).body(ErrorResponse.of(errorCode, bindingResult));
	}
}
