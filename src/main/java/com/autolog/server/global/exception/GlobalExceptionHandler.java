package com.autolog.server.global.exception;

import com.autolog.server.global.web.RequestHeaders;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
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

	/** 쿼리 파라미터·경로 변수 누락이나 타입 불일치(예: 숫자 자리에 문자). */
	@ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
	public ResponseEntity<ErrorResponse> handleInvalidParameter(Exception e) {
		return respond(ErrorCode.INVALID_INPUT);
	}

	/** JSON 본문을 받는 엔드포인트에 Content-Type이 없거나 JSON이 아닌 경우. */
	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	public ResponseEntity<ErrorResponse> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e) {
		ErrorCode errorCode = ErrorCode.UNSUPPORTED_MEDIA_TYPE;
		// 받을 수 있는 형식을 Accept 헤더로 알려준다(RFC 9110 15.5.16, Spring 기본 처리와 같음)
		return ResponseEntity.status(errorCode.getStatus())
				.header(HttpHeaders.ACCEPT, MediaType.toString(e.getSupportedMediaTypes()))
				.body(ErrorResponse.of(errorCode));
	}

	/**
	 * Accept 헤더에 맞는 응답 형식이 없는 경우(예: SSE 스트림을 application/json으로 요청).
	 * 클라이언트가 받을 수 있는 형식을 모르므로 본문 없이 406만 준다.
	 */
	@ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
	public ResponseEntity<Void> handleMediaTypeNotAcceptable(HttpMediaTypeNotAcceptableException e) {
		return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).build();
	}

	/**
	 * 클라이언트가 끊긴 뒤 비동기 응답(SSE)에 쓰려다 난 실패. 정상적인 연결 종료라서 catch-all(500, ERROR 로그)로 보내지 않는다.
	 * 응답은 이미 쓸 수 없으므로 아무것도 쓰지 않는다. void 핸들러가 응답을 처리한 것으로 인정되려면
	 * {@link HttpServletResponse} 인자가 있어야 한다(없으면 뷰 렌더링을 시도한다).
	 */
	@ExceptionHandler(AsyncRequestNotUsableException.class)
	public void handleAsyncRequestNotUsable(AsyncRequestNotUsableException e, HttpServletResponse response) {
		log.debug("Async response no longer usable (client disconnected): {}", e.getMessage());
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
