package com.bondforge.batch;

/**
 * Thrown on file-level batch failures (unreadable, empty, duplicate headers, missing required columns).
 */
public final class FileValidationException extends RuntimeException {

    private final String code;

    public FileValidationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
