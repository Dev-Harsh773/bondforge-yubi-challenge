package com.bondforge.core.schedule;

import java.time.LocalDate;

/**
 * Single cash-flow entry in a bond's payment schedule.
 */
public record CashFlow(
        int periodIndex,
        LocalDate accrualStart,
        LocalDate accrualEnd,
        LocalDate paymentDate,
        LocalDate refStart,
        LocalDate refEnd,
        double accrualFraction,
        double couponAmount,
        double principalAmount,
        double totalAmount
) {
}
