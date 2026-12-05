package com.yubi.parvector.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ParVector immutable bond term-sheet and valuation input specification.
 */
public record BondSpec(
        String bondId,
        BigDecimal faceValue,
        BigDecimal couponRate,
        int frequency,
        LocalDate issueDate,
        LocalDate maturityDate,
        LocalDate settlementDate,
        DayCountConvention dayCountConvention,
        BusinessDayConvention businessDayConvention,
        boolean endOfMonth,
        BigDecimal yieldToMaturity,
        BigDecimal targetCleanPrice,
        Set<LocalDate> holidays,
        List<BigDecimal> amortizationSchedule,
        Map<LocalDate, BigDecimal> callSchedule,
        DemandCurveSpec demandCurve
) {
    public BondSpec {
        if (bondId == null || bondId.isBlank()) {
            throw new IllegalArgumentException("bondId is required");
        }
        if (faceValue == null || faceValue.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("faceValue must be positive");
        }
        if (couponRate == null || couponRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("couponRate must be non-negative");
        }
        if (frequency != 0 && frequency != 1 && frequency != 2 && frequency != 4 && frequency != 12) {
            throw new IllegalArgumentException("frequency must be 0, 1, 2, 4, or 12");
        }
        if (issueDate == null || maturityDate == null || settlementDate == null) {
            throw new IllegalArgumentException("issueDate, maturityDate, and settlementDate are required");
        }
        if (maturityDate.isBefore(issueDate)) {
            throw new IllegalArgumentException("maturityDate cannot precede issueDate");
        }
        if (settlementDate.isBefore(issueDate) || settlementDate.isAfter(maturityDate)) {
            throw new IllegalArgumentException("settlementDate must lie within [issueDate, maturityDate]");
        }
        if (dayCountConvention == null) {
            dayCountConvention = DayCountConvention.ACT_365F;
        }
        if (businessDayConvention == null) {
            businessDayConvention = BusinessDayConvention.MODIFIED_FOLLOWING;
        }
        holidays = holidays == null ? Collections.emptySet() : Set.copyOf(holidays);
        amortizationSchedule = amortizationSchedule == null ? Collections.emptyList() : List.copyOf(amortizationSchedule);
        callSchedule = callSchedule == null ? Collections.emptyMap() : Map.copyOf(callSchedule);
    }

    public static BondSpec vanilla(
            String bondId,
            BigDecimal faceValue,
            BigDecimal couponRate,
            int frequency,
            LocalDate issueDate,
            LocalDate maturityDate,
            LocalDate settlementDate,
            DayCountConvention dcc,
            BigDecimal ytm
    ) {
        return new BondSpec(
                bondId, faceValue, couponRate, frequency,
                issueDate, maturityDate, settlementDate,
                dcc, BusinessDayConvention.UNADJUSTED, true,
                ytm, null, Set.of(), List.of(), Map.of(), null
        );
    }
}
