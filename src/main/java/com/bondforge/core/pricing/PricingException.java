package com.bondforge.core.pricing;

/**
 * Typed domain exception carrying an A5.8 error code, field name, and actionable suggestion.
 */
public final class PricingException extends RuntimeException {

    private final String errorCode;
    private final String field;
    private final String suggestion;

    public PricingException(String errorCode, String field, String message, String suggestion) {
        super(message);
        this.errorCode = errorCode;
        this.field = field;
        this.suggestion = suggestion;
    }

    public String errorCode() {
        return errorCode;
    }

    public String field() {
        return field;
    }

    public String suggestion() {
        return suggestion;
    }
}
