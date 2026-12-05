package com.yubi.parvector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubi.parvector.benchmark.BenchmarkRunner;
import com.yubi.parvector.daycount.DayCountCalculator;
import com.yubi.parvector.model.*;
import com.yubi.parvector.pricing.BondPricingEngine;
import com.yubi.parvector.risk.RiskAndElasticityEngine;
import com.yubi.parvector.schedule.CashFlowScheduleGenerator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ParVector stress & adversarial boundary test suite covering leap-year dates, T=0 maturity,
 * zero-coupon distressed bonds, negative yields, callable Yield-to-Worst, and 10k parallel bursts.
 */
class AdversarialEdgeCasesTest {

    private final DayCountCalculator dayCount = new DayCountCalculator();
    private final CashFlowScheduleGenerator scheduleGen = new CashFlowScheduleGenerator(dayCount);
    private final RiskAndElasticityEngine riskEngine = new RiskAndElasticityEngine();
    private final BondPricingEngine engine = new BondPricingEngine(scheduleGen, riskEngine);

    @Test
    void testLeapYearFeb29MaturityAndSettlement() {
        LocalDate issue = LocalDate.of(2024, 2, 29);
        LocalDate maturity = LocalDate.of(2028, 2, 29);
        LocalDate settle = LocalDate.of(2026, 2, 28);

        BondSpec spec = BondSpec.vanilla(
                "PARVECTOR-LEAP-2028", new BigDecimal("1000.00"), new BigDecimal("0.065"), 2,
                issue, maturity, settle, DayCountConvention.ACT_ACT_ICMA, new BigDecimal("0.062")
        );
        PricingResult res = engine.evaluate(spec);
        assertNotNull(res);
        assertTrue(res.dirtyPrice().compareTo(BigDecimal.ZERO) > 0);
        assertTrue(res.accruedInterest().compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    void testSameDayMaturityTZero() {
        LocalDate maturity = LocalDate.of(2026, 12, 15);
        BondSpec spec = BondSpec.vanilla(
                "PARVECTOR-MATURED-T0", new BigDecimal("100.00"), new BigDecimal("0.08"), 2,
                LocalDate.of(2021, 12, 15), maturity, maturity,
                DayCountConvention.ACT_365F, new BigDecimal("0.05")
        );
        PricingResult res = engine.evaluate(spec);
        assertEquals(100.0, res.cleanPrice().doubleValue(), 1e-12);
        assertEquals(0.0, res.accruedInterest().doubleValue(), 1e-12);
        assertEquals(0.0, res.modifiedDuration().doubleValue(), 1e-12);
    }

    @Test
    void testZeroCouponDistressedAndNegativeYields() {
        LocalDate issue = LocalDate.of(2026, 1, 1);
        LocalDate maturity = LocalDate.of(2036, 1, 1);
        LocalDate settle = LocalDate.of(2026, 6, 1);

        BondSpec distressed = BondSpec.vanilla(
                "PARVECTOR-DISTRESSED-85", new BigDecimal("100.00"), BigDecimal.ZERO, 0,
                issue, maturity, settle, DayCountConvention.ACT_365F, new BigDecimal("0.85")
        );
        PricingResult resDistressed = engine.evaluate(distressed);
        assertTrue(resDistressed.dirtyPrice().compareTo(BigDecimal.ZERO) > 0);

        BondSpec inverseDistressed = new BondSpec(
                "PARVECTOR-DISTRESSED-INV", new BigDecimal("100.00"), BigDecimal.ZERO, 0,
                issue, maturity, settle, DayCountConvention.ACT_365F,
                BusinessDayConvention.UNADJUSTED, true,
                null, resDistressed.cleanPrice(), Set.of(), List.of(), Map.of(), null
        );
        PricingResult solved = engine.evaluate(inverseDistressed);
        assertEquals(0.85, solved.yieldToMaturity().doubleValue(), 1e-9);

        BondSpec negYield = BondSpec.vanilla(
                "PARVECTOR-NEG-YIELD", new BigDecimal("100.00"), BigDecimal.ZERO, 0,
                issue, maturity, settle, DayCountConvention.ACT_365F, new BigDecimal("-0.015")
        );
        PricingResult resNeg = engine.evaluate(negYield);
        assertTrue(resNeg.dirtyPrice().compareTo(new BigDecimal("100.00")) > 0);
    }

    @Test
    void testCallableBondYieldToWorst() {
        LocalDate issue = LocalDate.of(2026, 1, 15);
        LocalDate callDate = LocalDate.of(2029, 1, 15);
        LocalDate maturity = LocalDate.of(2034, 1, 15);
        LocalDate settle = LocalDate.of(2026, 2, 15);

        BondSpec callable = new BondSpec(
                "PARVECTOR-CALLABLE-1", new BigDecimal("100.00"), new BigDecimal("0.10"), 2,
                issue, maturity, settle, DayCountConvention.ACT_365F,
                BusinessDayConvention.MODIFIED_FOLLOWING, true,
                new BigDecimal("0.05"), null, Set.of(), List.of(),
                Map.of(callDate, new BigDecimal("101.00")), null
        );
        PricingResult res = engine.evaluate(callable);
        assertTrue(res.yieldToWorst().compareTo(res.yieldToMaturity()) < 0);
    }

    @Test
    void testTenThousandBondParallelStressBurst() {
        BenchmarkRunner runner = new BenchmarkRunner(engine, new ObjectMapper().findAndRegisterModules());
        BenchmarkRunner.BenchmarkReport report = runner.runDefaultSuite();
        assertEquals("ParVector", report.engineName());
        assertEquals(10_000, report.invariantChecksPassed());
        assertTrue(report.maxRoundTripError() < 1e-10);
    }
}
