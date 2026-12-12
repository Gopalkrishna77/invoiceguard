package com.invoiceguard.shared;

import org.springframework.http.HttpStatus;

/** An error the client can act on. Its message is shown to the user, so it must not leak internals. */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;

	public ApiException(HttpStatus status, String code, String message) {
		super(message);
		this.status = status;
		this.code = code;
	}

	public HttpStatus status() {
		return status;
	}

	public String code() {
		return code;
	}

	public static ApiException notFound(String what) {
		return new ApiException(HttpStatus.NOT_FOUND, "not_found", what + " was not found.");
	}

	public static ApiException forbidden() {
		return new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Your role does not allow this action.");
	}

	public static ApiException conflict(String code, String message) {
		return new ApiException(HttpStatus.CONFLICT, code, message);
	}

	public static ApiException badRequest(String code, String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, code, message);
	}

	public static ApiException unauthorized(String code, String message) {
		return new ApiException(HttpStatus.UNAUTHORIZED, code, message);
	}

	public static ApiException tooManyRequests() {
		return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
				"Too many attempts. Wait a few minutes and try again.");
	}
}
