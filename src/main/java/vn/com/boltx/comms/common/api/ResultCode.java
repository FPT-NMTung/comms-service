package vn.com.boltx.comms.common.api;

import org.springframework.http.HttpStatus;

/** Value of {@code iRc}: 1 on success, otherwise the matching HTTP status. */
public enum ResultCode {

	SUCCESS(1, HttpStatus.OK, "Thành công"),
	BAD_REQUEST(400, HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ"),
	UNAUTHORIZED(401, HttpStatus.UNAUTHORIZED, "Chưa xác thực"),
	FORBIDDEN(403, HttpStatus.FORBIDDEN, "Không đủ quyền"),
	NOT_FOUND(404, HttpStatus.NOT_FOUND, "Không tìm thấy"),
	METHOD_NOT_ALLOWED(405, HttpStatus.METHOD_NOT_ALLOWED, "Phương thức không được hỗ trợ"),
	UNSUPPORTED_MEDIA_TYPE(415, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Content-Type không được hỗ trợ"),
	INTERNAL_ERROR(500, HttpStatus.INTERNAL_SERVER_ERROR, "Lỗi hệ thống"),
	BAD_GATEWAY(502, HttpStatus.BAD_GATEWAY, "Lỗi dịch vụ ngoài");

	private final int code;
	private final HttpStatus httpStatus;
	private final String defaultMessage;

	ResultCode(int code, HttpStatus httpStatus, String defaultMessage) {
		this.code = code;
		this.httpStatus = httpStatus;
		this.defaultMessage = defaultMessage;
	}

	public int code() {
		return code;
	}

	public HttpStatus httpStatus() {
		return httpStatus;
	}

	public String defaultMessage() {
		return defaultMessage;
	}

}
