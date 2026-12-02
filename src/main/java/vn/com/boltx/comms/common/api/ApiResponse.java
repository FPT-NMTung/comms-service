package vn.com.boltx.comms.common.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import vn.com.boltx.comms.common.web.TxId;

@JsonPropertyOrder({ "iRc", "sRs", "txId", "data" })
public record ApiResponse<T>(
		@JsonProperty("iRc") int iRc,
		@JsonProperty("sRs") String sRs,
		@JsonProperty("txId") String txId,
		@JsonProperty("data") T data) {

	public static <T> ApiResponse<T> ok(T data) {
		return of(ResultCode.SUCCESS, ResultCode.SUCCESS.defaultMessage(), data);
	}

	public static <T> ApiResponse<T> error(ResultCode code, String message, T data) {
		return of(code, message, data);
	}

	public static ApiResponse<Void> error(ResultCode code, String message) {
		return of(code, message, null);
	}

	/** For statuses not in {@link ResultCode}, e.g. Spring's 406. */
	public static <T> ApiResponse<T> error(int iRc, String message, T data) {
		return new ApiResponse<>(iRc, message, TxId.current(), data);
	}

	private static <T> ApiResponse<T> of(ResultCode code, String message, T data) {
		return new ApiResponse<>(code.code(), message, TxId.current(), data);
	}

}
