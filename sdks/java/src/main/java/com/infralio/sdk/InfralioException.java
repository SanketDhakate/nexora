package com.infralio.sdk;

import java.util.Map;

/** Thrown for every non-2xx response and for network failures (status == 0). */
public class InfralioException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int status;
    private final String code;
    private final transient Map<String, Object> fieldErrors;

    public InfralioException(int status, String code, String message, Map<String, Object> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors;
    }

    public int status() { return status; }
    public String code() { return code; }
    public Map<String, Object> fieldErrors() { return fieldErrors; }
}
