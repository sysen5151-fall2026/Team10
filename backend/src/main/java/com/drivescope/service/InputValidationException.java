package com.drivescope.service;

public class InputValidationException extends IllegalArgumentException {
    private final String code;

    public InputValidationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
