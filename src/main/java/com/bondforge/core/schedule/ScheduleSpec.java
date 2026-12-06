package com.bondforge.core.schedule;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCount;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.HolidayCalendar;
import com.bondforge.core.convention.WeekendsCalendar;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Immutable specification for generating a bond cash-flow schedule.
 */
public record ScheduleSpec(
        LocalDate issueDate,
        LocalDate maturityDate,
        LocalDate firstCouponDate,
        Frequency frequency,
        DayCount dayCount,
        BusinessDayConvention businessDayConvention,
        HolidayCalendar calendar,
        boolean eom,
        double faceValue,
        double couponRate,
        boolean adjustedAccrual
) {
    public ScheduleSpec {
        Objects.requireNonNull(issueDate, "issueDate");
        Objects.requireNonNull(maturityDate, "maturityDate");
        Objects.requireNonNull(frequency, "frequency");
        Objects.requireNonNull(dayCount, "dayCount");
        Objects.requireNonNull(businessDayConvention, "businessDayConvention");
        Objects.requireNonNull(calendar, "calendar");

        if (!maturityDate.isAfter(issueDate)) {
            throw new IllegalArgumentException(
                    "maturityDate (" + maturityDate + ") must be after issueDate (" + issueDate + ")");
        }
        if (firstCouponDate != null) {
            if (frequency.isZero()) {
                throw new IllegalArgumentException("firstCouponDate is not valid for ZERO frequency");
            }
            if (!firstCouponDate.isAfter(issueDate) || firstCouponDate.isAfter(maturityDate)) {
                throw new IllegalArgumentException(
                        "firstCouponDate (" + firstCouponDate + ") must be in (" + issueDate + ", " + maturityDate + "]");
            }
        }
        if (!Double.isFinite(faceValue) || faceValue <= 0.0) {
            throw new IllegalArgumentException("faceValue must be finite and > 0, got: " + faceValue);
        }
        if (!Double.isFinite(couponRate) || couponRate < 0.0) {
            throw new IllegalArgumentException("couponRate must be finite and >= 0, got: " + couponRate);
        }
    }

    public static Builder builder(LocalDate issueDate, LocalDate maturityDate) {
        return new Builder(issueDate, maturityDate);
    }

    public static final class Builder {
        private final LocalDate issueDate;
        private final LocalDate maturityDate;
        private LocalDate firstCouponDate;
        private Frequency frequency = Frequency.SEMI_ANNUAL;
        private DayCount dayCount;
        private BusinessDayConvention businessDayConvention = BusinessDayConvention.MODIFIED_FOLLOWING;
        private HolidayCalendar calendar = WeekendsCalendar.INSTANCE;
        private boolean eom = false;
        private double faceValue = 100.0;
        private double couponRate = 0.0;
        private boolean adjustedAccrual = true;

        private Builder(LocalDate issueDate, LocalDate maturityDate) {
            this.issueDate = issueDate;
            this.maturityDate = maturityDate;
        }

        public Builder firstCouponDate(LocalDate firstCouponDate) {
            this.firstCouponDate = firstCouponDate;
            return this;
        }

        public Builder frequency(Frequency frequency) {
            this.frequency = frequency;
            return this;
        }

        public Builder dayCount(DayCount dayCount) {
            this.dayCount = dayCount;
            return this;
        }

        public Builder businessDayConvention(BusinessDayConvention bdc) {
            this.businessDayConvention = bdc;
            return this;
        }

        public Builder calendar(HolidayCalendar calendar) {
            this.calendar = calendar;
            return this;
        }

        public Builder eom(boolean eom) {
            this.eom = eom;
            return this;
        }

        public Builder faceValue(double faceValue) {
            this.faceValue = faceValue;
            return this;
        }

        public Builder couponRate(double couponRate) {
            this.couponRate = couponRate;
            return this;
        }

        public Builder adjustedAccrual(boolean adjustedAccrual) {
            this.adjustedAccrual = adjustedAccrual;
            return this;
        }

        public ScheduleSpec build() {
            return new ScheduleSpec(
                    issueDate,
                    maturityDate,
                    firstCouponDate,
                    frequency,
                    dayCount,
                    businessDayConvention,
                    calendar,
                    eom,
                    faceValue,
                    couponRate,
                    adjustedAccrual
            );
        }
    }
}
