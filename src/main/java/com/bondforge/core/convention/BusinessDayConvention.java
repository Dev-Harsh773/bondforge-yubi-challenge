package com.bondforge.core.convention;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;

/**
 * Business-day adjustment conventions for non-business dates on a holiday calendar.
 */
public enum BusinessDayConvention {
    UNADJUSTED {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(calendar, "calendar");
            return date;
        }
    },
    FOLLOWING {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(calendar, "calendar");
            LocalDate d = date;
            while (!calendar.isBusinessDay(d)) {
                d = d.plusDays(1);
            }
            return d;
        }
    },
    MODIFIED_FOLLOWING {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(calendar, "calendar");
            LocalDate following = FOLLOWING.adjust(date, calendar);
            if (following.getMonth() != date.getMonth()) {
                return PRECEDING.adjust(date, calendar);
            }
            return following;
        }
    },
    PRECEDING {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(calendar, "calendar");
            LocalDate d = date;
            while (!calendar.isBusinessDay(d)) {
                d = d.minusDays(1);
            }
            return d;
        }
    };

    /**
     * Adjusts {@code date} according to this convention on {@code calendar}.
     */
    public abstract LocalDate adjust(LocalDate date, HolidayCalendar calendar);

    /**
     * Parses a business-day convention name or common alias (case-insensitive).
     */
    public static BusinessDayConvention parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Business-day convention cannot be blank");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
        return switch (norm) {
            case "UNADJUSTED", "NONE", "U" -> UNADJUSTED;
            case "FOLLOWING", "F" -> FOLLOWING;
            case "MODIFIED_FOLLOWING", "MOD_FOLLOWING", "MODFOLLOWING", "MF" -> MODIFIED_FOLLOWING;
            case "PRECEDING", "P" -> PRECEDING;
            default -> throw new IllegalArgumentException("Unsupported business-day convention: " + raw);
        };
    }
}
