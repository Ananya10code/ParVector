package com.yubi.parvector.schedule;

import com.yubi.parvector.daycount.DayCountCalculator;
import com.yubi.parvector.model.BondSpec;
import com.yubi.parvector.model.BusinessDayConvention;
import com.yubi.parvector.model.CashFlow;
import com.yubi.parvector.model.DayCountConvention;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * ParVector deterministic fixed-income cash-flow schedule generator with backward stub resolution,
 * EOM pinning, business-day rolling, sinking-fund amortization, and call schedules.
 */
@Component
public class CashFlowScheduleGenerator {

    private static final MathContext MC = DayCountCalculator.MC;
    private final DayCountCalculator dayCountCalculator;

    public CashFlowScheduleGenerator(DayCountCalculator dayCountCalculator) {
        this.dayCountCalculator = dayCountCalculator;
    }

    public record ScheduleBundle(
            List<CashFlow> futureCashFlows,
            BigDecimal accruedInterest,
            LocalDate currentPeriodStart,
            LocalDate currentPeriodEnd
    ) {}

    public ScheduleBundle generate(BondSpec spec) {
        LocalDate settlement = spec.settlementDate();
        LocalDate maturity = spec.maturityDate();

        if (settlement.equals(maturity)) {
            return new ScheduleBundle(List.of(), BigDecimal.ZERO, maturity, maturity);
        }

        if (spec.frequency() == 0 || spec.couponRate().compareTo(BigDecimal.ZERO) == 0 && spec.amortizationSchedule().isEmpty()) {
            BigDecimal yf = yearFractionFromSettlement(spec, settlement, maturity, spec.issueDate(), maturity);
            boolean callable = spec.callSchedule().containsKey(maturity);
            BigDecimal callPx = spec.callSchedule().getOrDefault(maturity, spec.faceValue());
            CashFlow bullet = new CashFlow(
                    spec.issueDate(),
                    maturity,
                    adjustBusinessDay(maturity, spec.businessDayConvention(), spec.holidays()),
                    BigDecimal.ZERO,
                    spec.faceValue(),
                    yf,
                    callable,
                    callPx
            );
            return new ScheduleBundle(List.of(bullet), BigDecimal.ZERO, spec.issueDate(), maturity);
        }

        int freq = spec.frequency() == 0 ? 1 : spec.frequency();
        int monthsPerPeriod = 12 / freq;
        List<LocalDate> unadjustedDates = buildBackwardDates(spec.issueDate(), maturity, monthsPerPeriod, spec.endOfMonth());

        int periodCount = unadjustedDates.size() - 1;
        List<BigDecimal> principalRepayments = resolvePrincipalSchedule(spec, periodCount);

        BigDecimal remainingNotional = spec.faceValue();
        BigDecimal accruedInterest = BigDecimal.ZERO;
        LocalDate currentStart = spec.issueDate();
        LocalDate currentEnd = maturity;
        List<CashFlow> futureFlows = new ArrayList<>();

        for (int i = 0; i < periodCount; i++) {
            LocalDate pStart = unadjustedDates.get(i);
            LocalDate pEnd = unadjustedDates.get(i + 1);
            LocalDate payDate = adjustBusinessDay(pEnd, spec.businessDayConvention(), spec.holidays());

            BigDecimal principalPaid = principalRepayments.get(i);
            BigDecimal periodCoupon = computePeriodCoupon(spec, remainingNotional, pStart, pEnd, freq);

            if (!pEnd.isAfter(settlement)) {
                remainingNotional = remainingNotional.subtract(principalPaid, MC);
                continue;
            }

            if (pStart.isBefore(settlement)) {
                currentStart = pStart;
                currentEnd = pEnd;
                BigDecimal accrualRatio = dayCountCalculator.couponPeriodAccrualFraction(
                        pStart, settlement, pEnd, spec.dayCountConvention(), freq
                );
                accruedInterest = periodCoupon.multiply(accrualRatio, MC);
            }

            BigDecimal yf = yearFractionFromSettlement(spec, settlement, pEnd, pStart, pEnd);
            boolean isCallable = spec.callSchedule().containsKey(pEnd);
            BigDecimal callPrice = spec.callSchedule().get(pEnd);

            futureFlows.add(new CashFlow(
                    pStart,
                    pEnd,
                    payDate,
                    periodCoupon,
                    principalPaid,
                    yf,
                    isCallable,
                    callPrice
            ));

            remainingNotional = remainingNotional.subtract(principalPaid, MC);
        }

        return new ScheduleBundle(Collections.unmodifiableList(futureFlows), accruedInterest, currentStart, currentEnd);
    }

    private List<LocalDate> buildBackwardDates(LocalDate issue, LocalDate maturity, int monthsStep, boolean eom) {
        List<LocalDate> dates = new ArrayList<>();
        dates.add(maturity);
        boolean pinEom = eom && maturity.getDayOfMonth() == YearMonth.from(maturity).lengthOfMonth();

        int step = 1;
        while (true) {
            LocalDate candidate = maturity.minusMonths((long) step * monthsStep);
            if (pinEom) {
                candidate = candidate.withDayOfMonth(YearMonth.from(candidate).lengthOfMonth());
            }
            if (!candidate.isAfter(issue)) {
                dates.add(issue);
                break;
            }
            dates.add(candidate);
            step++;
        }
        Collections.reverse(dates);
        return dates;
    }

    private BigDecimal computePeriodCoupon(
            BondSpec spec,
            BigDecimal notional,
            LocalDate pStart,
            LocalDate pEnd,
            int freq
    ) {
        if (spec.couponRate().compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        LocalDate nominalStart = pEnd.minusMonths(12L / freq);
        if (spec.endOfMonth() && pEnd.getDayOfMonth() == YearMonth.from(pEnd).lengthOfMonth()) {
            nominalStart = nominalStart.withDayOfMonth(YearMonth.from(nominalStart).lengthOfMonth());
        }

        boolean isRegularPeriod = pStart.equals(nominalStart);
        if (isRegularPeriod && (spec.dayCountConvention() == DayCountConvention.ACT_ACT_ICMA
                || spec.dayCountConvention() == DayCountConvention.THIRTY_360_US)) {
            return notional.multiply(spec.couponRate(), MC)
                    .divide(BigDecimal.valueOf(freq), MC);
        }

        BigDecimal yf = dayCountCalculator.yearFraction(
                pStart, pEnd, spec.dayCountConvention(), nominalStart, pEnd, freq
        );
        return notional.multiply(spec.couponRate(), MC).multiply(yf, MC);
    }

    private BigDecimal yearFractionFromSettlement(
            BondSpec spec,
            LocalDate settlement,
            LocalDate targetDate,
            LocalDate refStart,
            LocalDate refEnd
    ) {
        int freq = spec.frequency() == 0 ? 1 : spec.frequency();
        if (spec.dayCountConvention() == DayCountConvention.ACT_ACT_ICMA) {
            long fullPeriods = 0;
            LocalDate cursor = targetDate;
            int stepMonths = 12 / freq;
            while (cursor.minusMonths(stepMonths).isAfter(settlement)) {
                cursor = cursor.minusMonths(stepMonths);
                fullPeriods++;
            }
            BigDecimal stubFraction = dayCountCalculator.actActIcma(settlement, cursor, refStart, cursor, freq);
            return BigDecimal.valueOf(fullPeriods).divide(BigDecimal.valueOf(freq), MC).add(stubFraction, MC);
        }
        return dayCountCalculator.yearFraction(settlement, targetDate, spec.dayCountConvention(), refStart, refEnd, freq);
    }

    private List<BigDecimal> resolvePrincipalSchedule(BondSpec spec, int periodCount) {
        List<BigDecimal> schedule = new ArrayList<>(periodCount);
        if (spec.amortizationSchedule().isEmpty()) {
            for (int i = 0; i < periodCount - 1; i++) {
                schedule.add(BigDecimal.ZERO);
            }
            schedule.add(spec.faceValue());
            return schedule;
        }
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < periodCount; i++) {
            if (i < spec.amortizationSchedule().size()) {
                BigDecimal amt = spec.amortizationSchedule().get(i);
                schedule.add(amt);
                allocated = allocated.add(amt, MC);
            } else if (i == periodCount - 1) {
                BigDecimal remainder = spec.faceValue().subtract(allocated, MC).max(BigDecimal.ZERO);
                schedule.add(remainder);
            } else {
                schedule.add(BigDecimal.ZERO);
            }
        }
        return schedule;
    }

    public static LocalDate adjustBusinessDay(LocalDate date, BusinessDayConvention convention, Set<LocalDate> holidays) {
        if (convention == BusinessDayConvention.UNADJUSTED) {
            return date;
        }
        return switch (convention) {
            case FOLLOWING -> rollForward(date, holidays);
            case PRECEDING -> rollBackward(date, holidays);
            case MODIFIED_FOLLOWING -> {
                LocalDate rolled = rollForward(date, holidays);
                yield rolled.getMonthValue() != date.getMonthValue() ? rollBackward(date, holidays) : rolled;
            }
            case UNADJUSTED -> date;
        };
    }

    private static LocalDate rollForward(LocalDate date, Set<LocalDate> holidays) {
        LocalDate d = date;
        while (isNonBusinessDay(d, holidays)) {
            d = d.plusDays(1);
        }
        return d;
    }

    private static LocalDate rollBackward(LocalDate date, Set<LocalDate> holidays) {
        LocalDate d = date;
        while (isNonBusinessDay(d, holidays)) {
            d = d.minusDays(1);
        }
        return d;
    }

    private static boolean isNonBusinessDay(LocalDate date, Set<LocalDate> holidays) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY || holidays.contains(date);
    }
}
