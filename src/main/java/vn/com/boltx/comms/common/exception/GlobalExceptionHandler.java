package vn.com.boltx.comms.common.exception;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import vn.com.boltx.comms.common.api.ApiResponse;
import vn.com.boltx.comms.common.api.FieldViolation;
import vn.com.boltx.comms.common.api.ResultCode;

/** The only place that decides the HTTP status of an error. */
@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ApiResponse<List<FieldViolation>>> handleBodyInvalid(MethodArgumentNotValidException ex) {
		List<FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
				.map(e -> new FieldViolation(e.getField(), e.getDefaultMessage()))
				.toList();
		return respond(ResultCode.BAD_REQUEST, ResultCode.BAD_REQUEST.defaultMessage(), violations);
	}

	@ExceptionHandler(HandlerMethodValidationException.class)
	ResponseEntity<ApiResponse<List<FieldViolation>>> handleParamsInvalid(HandlerMethodValidationException ex) {
		List<FieldViolation> violations = ex.getParameterValidationResults().stream()
				.flatMap(r -> r.getResolvableErrors().stream()
						.map(e -> new FieldViolation(r.getMethodParameter().getParameterName(), e.getDefaultMessage())))
				.toList();
		return respond(ResultCode.BAD_REQUEST, ResultCode.BAD_REQUEST.defaultMessage(), violations);
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
		log.debug("Unreadable body", ex);
		return respond(ResultCode.BAD_REQUEST, "Body không đọc được: thiếu hoặc sai định dạng JSON", null);
	}

	@ExceptionHandler({ MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class })
	ResponseEntity<ApiResponse<Void>> handleBadParam(Exception ex) {
		return respond(ResultCode.BAD_REQUEST, ex.getMessage(), null);
	}

	@ExceptionHandler(NoResourceFoundException.class)
	ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException ex) {
		return respond(ResultCode.NOT_FOUND, "Không có API " + ex.getHttpMethod() + " /" + ex.getResourcePath(), null);
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	ResponseEntity<ApiResponse<Void>> handleMethod(HttpRequestMethodNotSupportedException ex) {
		return respond(ResultCode.METHOD_NOT_ALLOWED, ex.getMessage(), null);
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	ResponseEntity<ApiResponse<Void>> handleMediaType(HttpMediaTypeNotSupportedException ex) {
		return respond(ResultCode.UNSUPPORTED_MEDIA_TYPE, ex.getMessage(), null);
	}

	// Catch-all: anything not mapped above is a 500; details stay in the log.
	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {
		// Keep Spring's own 4xx (e.g. 406) instead of turning them into 500.
		if (ex instanceof ErrorResponse er && er.getStatusCode().is4xxClientError()) {
			log.info("Request rejected: {}", ex.getMessage());
			return respond(er.getStatusCode().value(), er.getStatusCode(), ex.getMessage(), null);
		}

		// Details stay in the log, found by txId.
		log.error("Unexpected error", ex);
		return respond(ResultCode.INTERNAL_ERROR, "Lỗi hệ thống, tra log theo txId", null);
	}

	private <T> ResponseEntity<ApiResponse<T>> respond(ResultCode code, String message, T data) {
		return respond(code.code(), code.httpStatus(), message, data);
	}

	private <T> ResponseEntity<ApiResponse<T>> respond(int iRc, HttpStatusCode status, String message, T data) {
		return ResponseEntity.status(status).body(ApiResponse.error(iRc, message, data));
	}

}
