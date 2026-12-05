package com.yubi.parvector.daycount;

import com.yubi.parvector.model.DayCountConvention;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

/**
 * ParVector deterministic fixed-income day-count fraction calculator using 34-digit DECIMAL128 precision.
 */
@Component
public class DayCountCalculator {

    public static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal DAYS_360 = BigDecimal.valueOf(360);
    private static final BigDecimal DAYS_365 = BigDecimal.valueOf(365);
    private static final BigDecimal DAYS_30 = BigDecimal.valueOf(30);

    public BigDecimal yearFraction(
            LocalDate start,
            LocalDate end,
            DayCountConvention convention,
            LocalDate refPeriodStart,
            LocalDate refPeriodEnd,
            int frequency
    ) {
        if (start.equals(end)) {
            return BigDecimal.ZERO;
        }
        if (end.isBefore(start)) {
            return yearFraction(end, start, convention, refPeriodStart, refPeriodEnd, frequency).negate(MC);
        }

        return switch (convention) {
            case ACT_360 -> BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end))
                    .divide(DAYS_360, MC);
            case ACT_365F -> BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end))
                    .divide(DAYS_365, MC);
            case THIRTY_360_US -> thirty360US(start, end);
            case ACT_ACT_ICMA -> actActIcma(start, end, refPeriodStart, refPeriodEnd, frequency);
        };
    }

    public BigDecimal thirty360US(LocalDate d1, LocalDate d2) {
        int y1 = d1.getYear();
        int m1 = d1.getMonthValue();
        int day1 = d1.getDayOfMonth();

        int y2 = d2.getYear();
        int m2 = d2.getMonthValue();
        int day2 = d2.getDayOfMonth();

        boolean d1IsLastFeb = isLastDayOfFebruary(d1);
        boolean d2IsLastFeb = isLastDayOfFebruary(d2);

        if (d1IsLastFeb && d2IsLastFeb) {
            day2 = 30;
        }
        if (d1IsLastFeb) {
            day1 = 30;
        }
        if (day2 == 31 && (day1 == 30 || day1 == 31)) {
            day2 = 30;
        }
        if (day1 == 31) {
            day1 = 30;
        }

        BigDecimal numerator = DAYS_360.multiply(BigDecimal.valueOf(y2 - y1), MC)
                .add(DAYS_30.multiply(BigDecimal.valueOf(m2 - m1), MC), MC)
                .add(BigDecimal.valueOf(day2 - day1), MC);

        return numerator.divide(DAYS_360, MC);
    }

    public BigDecimal actActIcma(
            LocalDate start,
            LocalDate end,
            LocalDate refStart,
            LocalDate refEnd,
            int frequency
    ) {
        int effectiveFreq = frequency <= 0 ? 1 : frequency;
        LocalDate pStart = refStart != null ? refStart : start;
        LocalDate pEnd = refEnd != null ? refEnd : pStart.plusMonths(12L / effectiveFreq);

        long periodDays = ChronoUnit.DAYS.between(pStart, pEnd);
        if (periodDays <= 0) {
            return BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end)).divide(DAYS_365, MC);
        }

        long accruedDays = ChronoUnit.DAYS.between(start, end);
        BigDecimal denom = BigDecimal.valueOf(effectiveFreq).multiply(BigDecimal.valueOf(periodDays), MC);
        return BigDecimal.valueOf(accruedDays).divide(denom, MC);
    }

    public BigDecimal couponPeriodAccrualFraction(
            LocalDate periodStart,
            LocalDate settlementDate,
            LocalDate periodEnd,
            DayCountConvention convention,
            int frequency
    ) {
        if (!settlementDate.isAfter(periodStart)) {
            return BigDecimal.ZERO;
        }
        if (!settlementDate.isBefore(periodEnd)) {
            return BigDecimal.ONE;
        }
        if (convention == DayCountConvention.THIRTY_360_US) {
            BigDecimal num = thirty360US(periodStart, settlementDate);
            BigDecimal den = thirty360US(periodStart, periodEnd);
            return den.compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO : num.divide(den, MC);
        }
        long accrued = ChronoUnit.DAYS.between(periodStart, settlementDate);
        long total = ChronoUnit.DAYS.between(periodStart, periodEnd);
        return total <= 0 ? BigDecimal.ZERO : BigDecimal.valueOf(accrued).divide(BigDecimal.valueOf(total), MC);
    }

    public static boolean isLastDayOfFebruary(LocalDate date) {
        return date.getMonthValue() == 2 && date.getDayOfMonth() == YearMonth.from(date).lengthOfMonth();
    }
}
