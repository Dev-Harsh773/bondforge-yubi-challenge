package com.bondforge.batch;

import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.validation.RowValidator;
import com.bondforge.validation.ValidationIssue;

import java.util.List;

/**
 * Per-row outcome of batch validation and pricing.
 */
public record RowResult(
        long rowNumber,
        String bondId,
        String isin,
        String rawLine,
        RowValidator.ValidatedRow validatedRow,
        PriceResult priceResult,
        RiskMetrics riskMetrics,
        List<ShockRow> shockRows,
        double solvedYtmDecimal,
        List<ValidationIssue> errors,
        List<ValidationIssue> warnings
) {
    public enum Status {
        PRICED,
        PRICED_WITH_WARNINGS,
        REJECTED
    }

    public Status status() {
        if (!errors.isEmpty()) {
            return Status.REJECTED;
        }
        if (!warnings.isEmpty()) {
            return Status.PRICED_WITH_WARNINGS;
        }
        return Status.PRICED;
    }
}
