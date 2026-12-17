package com.xdsdata.taskflow.common.error;

import java.util.Map;

import org.springframework.http.HttpStatus;

/** A service TaskFlow depends on (the identity provider) could not be reached or answered unexpectedly. */
public class ServiceUnavailableException extends ApiException {

	public ServiceUnavailableException(String code, String message) {
		super(HttpStatus.SERVICE_UNAVAILABLE, code, message, Map.of());
	}

}
