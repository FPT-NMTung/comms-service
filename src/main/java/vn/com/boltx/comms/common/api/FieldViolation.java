package vn.com.boltx.comms.common.api;

/** Returned in {@code data} when {@code iRc = 400}. */
public record FieldViolation(String field, String message) {
}
