package com.bondforge.core.convention;

import java.time.LocalDate;

/**
 * Default holiday calendar treating only Saturdays and Sundays as non-business days.
 */
public final class WeekendsCalendar implements HolidayCalendar {

    public static final WeekendsCalendar INSTANCE = new WeekendsCalendar();

    private WeekendsCalendar() {
    }

    @Override
    public String name() {
        return "WEEKENDS";
    }

    @Override
    public boolean isHoliday(LocalDate date) {
        return false;
    }
}
