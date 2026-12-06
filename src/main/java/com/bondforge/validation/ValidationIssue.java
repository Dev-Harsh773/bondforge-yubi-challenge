package com.bondforge.validation;

/**
 * Structured error or warning emitted for a single CSV row.
 */
public record ValidationIssue(
        long rowNumber,
        String bondId,
        String field,
        String code,
        String message,
        String suggestion,
        String rawLine
) {
}
