package com.bondforge.core.schedule;

import com.bondforge.core.convention.HolidayCalendar;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Resolves a bond's settlement date from either an explicit settlement date
 * or a trade date plus T+N business-day lag on a holiday calendar.
 */
public final class SettlementResolver {

    private SettlementResolver() {
    }

    /**
     * Returns {@code explicitSettlementDate} if non-null; otherwise advances
     * {@code tradeDate} by {@code settlementLag} business days on {@code calendar}.
     */
    public static LocalDate resolve(
            LocalDate explicitSettlementDate,
            LocalDate tradeDate,
            Integer settlementLag,
            HolidayCalendar calendar) {
        Objects.requireNonNull(calendar, "calendar");
        if (explicitSettlementDate != null) {
            return explicitSettlementDate;
        }
        if (tradeDate == null) {
            throw new IllegalArgumentException("Either explicit settlement date or trade date must be provided");
        }
        int lag = settlementLag != null ? settlementLag : 0;
        if (lag < 0) {
            throw new IllegalArgumentException("settlementLag must be >= 0, got: " + lag);
        }
        return calendar.advanceBusinessDays(tradeDate, lag);
    }

    public static LocalDate resolveFromTradeDate(LocalDate tradeDate, int settlementLag, HolidayCalendar calendar) {
        return resolve(null, tradeDate, settlementLag, calendar);
    }
}
