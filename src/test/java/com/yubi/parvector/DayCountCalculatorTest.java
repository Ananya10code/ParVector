package com.yubi.parvector;

import com.yubi.parvector.daycount.DayCountCalculator;
import com.yubi.parvector.model.BusinessDayConvention;
import com.yubi.parvector.model.DayCountConvention;
import com.yubi.parvector.schedule.CashFlowScheduleGenerator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DayCountCalculatorTest {

    private final DayCountCalculator calc = new DayCountCalculator();

    @Test
    void testAct360AndAct365F() {
        LocalDate d1 = LocalDate.of(2026, 1, 1);
        LocalDate d2 = LocalDate.of(2026, 7, 1);
        BigDecimal yf360 = calc.yearFraction(d1, d2, DayCountConvention.ACT_360, d1, d2, 2);
        BigDecimal yf365 = calc.yearFraction(d1, d2, DayCountConvention.ACT_365F, d1, d2, 2);

        assertEquals(181.0 / 360.0, yf360.doubleValue(), 1e-12);
        assertEquals(181.0 / 365.0, yf365.doubleValue(), 1e-12);
    }

    @Test
    void testThirty360USLeapYearFebruaryRules() {
        LocalDate feb29 = LocalDate.of(2028, 2, 29);
        LocalDate aug31 = LocalDate.of(2028, 8, 31);
        BigDecimal yf = calc.thirty360US(feb29, aug31);
        assertEquals(0.5, yf.doubleValue(), 1e-12);

        BigDecimal fullYear = calc.thirty360US(LocalDate.of(2026, 2, 28), LocalDate.of(2027, 2, 28));
        assertEquals(1.0, fullYear.doubleValue(), 1e-12);
    }

    @Test
    void testActActIcma() {
        LocalDate pStart = LocalDate.of(2026, 1, 15);
        LocalDate pEnd = LocalDate.of(2026, 7, 15);
        LocalDate settle = LocalDate.of(2026, 4, 15);
        BigDecimal yf = calc.actActIcma(settle, pEnd, pStart, pEnd, 2);
        assertEquals(91.0 / (2.0 * 181.0), yf.doubleValue(), 1e-12);
    }

    @Test
    void testModifiedFollowingMonthEndRoll() {
        LocalDate satJan31 = LocalDate.of(2026, 1, 31);
        LocalDate rolled = CashFlowScheduleGenerator.adjustBusinessDay(
                satJan31, BusinessDayConvention.MODIFIED_FOLLOWING, Set.of()
        );
        assertEquals(LocalDate.of(2026, 1, 30), rolled);
    }
}
