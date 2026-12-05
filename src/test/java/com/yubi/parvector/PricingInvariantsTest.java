package com.yubi.parvector;

import com.yubi.parvector.daycount.DayCountCalculator;
import com.yubi.parvector.model.*;
import com.yubi.parvector.pricing.BondPricingEngine;
import com.yubi.parvector.risk.RiskAndElasticityEngine;
import com.yubi.parvector.schedule.CashFlowScheduleGenerator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ParVector JUnit 5 suite verifying the 6 non-negotiable mathematical invariants across 500+ randomized bonds.
 */
class PricingInvariantsTest {

    private final DayCountCalculator dayCount = new DayCountCalculator();
    private final CashFlowScheduleGenerator scheduleGen = new CashFlowScheduleGenerator(dayCount);
    private final RiskAndElasticityEngine riskEngine = new RiskAndElasticityEngine();
    private final BondPricingEngine engine = new BondPricingEngine(scheduleGen, riskEngine);

    @Test
    void invariant1_parBondIdentityOnCouponDate() {
        for (int years : new int[]{1, 2, 5, 10, 20}) {
            for (int freq : new int[]{1, 2, 4}) {
                BigDecimal rate = new BigDecimal("0.075");
                LocalDate issue = LocalDate.of(2026, 1, 15);
                LocalDate maturity = issue.plusYears(years);
                BondSpec spec = BondSpec.vanilla(
                        "PARVECTOR-PAR-" + years + "-" + freq,
                        new BigDecimal("100.00"),
                        rate,
                        freq,
                        issue,
                        maturity,
                        issue,
                        DayCountConvention.ACT_ACT_ICMA,
                        rate
                );
                PricingResult res = engine.evaluate(spec);
                assertEquals(0.0, res.accruedInterest().doubleValue(), 1e-12);
                assertEquals(100.0, res.cleanPrice().doubleValue(), 1e-9);
                assertEquals(100.0, res.dirtyPrice().doubleValue(), 1e-9);
            }
        }
    }

    @Test
    void invariant2_priceYieldRoundTripParityAcross500Bonds() {
        Random rng = new Random(42L);
        DayCountConvention[] dccs = DayCountConvention.values();
        int[] freqs = {1, 2, 4};

        for (int i = 0; i < 500; i++) {
            int years = 1 + rng.nextInt(15);
            int freq = freqs[i % freqs.length];
            LocalDate issue = LocalDate.of(2025, 3, 1);
            LocalDate maturity = issue.plusYears(years);
            LocalDate settle = issue.plusDays(rng.nextInt(300));
            BigDecimal coupon = BigDecimal.valueOf(0.01 + rng.nextDouble() * 0.12);
            BigDecimal targetYtm = BigDecimal.valueOf(-0.02 + rng.nextDouble() * 0.52);

            BondSpec forward = BondSpec.vanilla(
                    "PARVECTOR-RT-" + i, new BigDecimal("100.00"), coupon, freq,
                    issue, maturity, settle, dccs[i % dccs.length], targetYtm
            );
            PricingResult priced = engine.evaluate(forward);

            BondSpec inverse = new BondSpec(
                    "PARVECTOR-RT-INV-" + i, new BigDecimal("100.00"), coupon, freq,
                    issue, maturity, settle, dccs[i % dccs.length],
                    BusinessDayConvention.UNADJUSTED, true,
                    null, priced.cleanPrice(), Set.of(), List.of(), Map.of(), null
            );
            PricingResult solved = engine.evaluate(inverse);

            double err = solved.yieldToMaturity().subtract(targetYtm).abs().doubleValue();
            assertTrue(err < 1e-10, "Round-trip error exceeded 1e-10 on case " + i + ": " + err);
        }
    }

    @Test
    void invariant3_cleanDirtyDecompositionIdentity() {
        LocalDate issue = LocalDate.of(2026, 1, 15);
        LocalDate maturity = LocalDate.of(2031, 1, 15);
        for (int dayOffset = 0; dayOffset <= 365; dayOffset += 7) {
            LocalDate settle = issue.plusDays(dayOffset);
            BondSpec spec = BondSpec.vanilla(
                    "PARVECTOR-CD-" + dayOffset, new BigDecimal("100.00"), new BigDecimal("0.08"), 2,
                    issue, maturity, settle, DayCountConvention.ACT_365F, new BigDecimal("0.065")
            );
            PricingResult res = engine.evaluate(spec);
            BigDecimal diff = res.dirtyPrice().subtract(res.cleanPrice());
            assertEquals(res.accruedInterest().doubleValue(), diff.doubleValue(), 1e-11);
            assertTrue(res.accruedInterest().compareTo(BigDecimal.ZERO) >= 0);
        }
    }

    @Test
    void invariant4_monotonicityAndStrictConvexity() {
        LocalDate issue = LocalDate.of(2026, 1, 1);
        LocalDate maturity = LocalDate.of(2036, 1, 1);
        double[] yields = {-0.01, 0.02, 0.05, 0.10, 0.25, 0.45};
        double prevPrice = Double.MAX_VALUE;

        for (double y : yields) {
            BondSpec spec = BondSpec.vanilla(
                    "PARVECTOR-MONO-" + y, new BigDecimal("100.00"), new BigDecimal("0.06"), 2,
                    issue, maturity, LocalDate.of(2026, 4, 1),
                    DayCountConvention.ACT_365F, BigDecimal.valueOf(y)
            );
            PricingResult res = engine.evaluate(spec);
            double currentPrice = res.dirtyPrice().doubleValue();
            assertTrue(currentPrice < prevPrice, "Price must strictly decrease as yield rises");
            assertTrue(res.convexity().compareTo(BigDecimal.ZERO) > 0, "Convexity must be strictly positive");
            prevPrice = currentPrice;
        }
    }

    @Test
    void invariant5_secondOrderTaylorApproximationBound() {
        LocalDate issue = LocalDate.of(2026, 1, 15);
        LocalDate maturity = LocalDate.of(2036, 1, 15);
        LocalDate settle = LocalDate.of(2026, 5, 10);
        BigDecimal baseY = new BigDecimal("0.065");
        BigDecimal dy = new BigDecimal("0.001");

        BondSpec baseSpec = BondSpec.vanilla(
                "PARVECTOR-TAYLOR-BASE", new BigDecimal("100.00"), new BigDecimal("0.07"), 2,
                issue, maturity, settle, DayCountConvention.ACT_365F, baseY
        );
        BondSpec shockedSpec = BondSpec.vanilla(
                "PARVECTOR-TAYLOR-SHOCK", new BigDecimal("100.00"), new BigDecimal("0.07"), 2,
                issue, maturity, settle, DayCountConvention.ACT_365F, baseY.add(dy)
        );

        PricingResult base = engine.evaluate(baseSpec);
        PricingResult shocked = engine.evaluate(shockedSpec);

        BigDecimal p = base.dirtyPrice();
        BigDecimal exactDeltaP = shocked.dirtyPrice().subtract(p);
        BigDecimal term1 = base.modifiedDuration().negate().multiply(p).multiply(dy);
        BigDecimal term2 = new BigDecimal("0.5").multiply(base.convexity()).multiply(p).multiply(dy.pow(2));
        BigDecimal taylorDeltaP = term1.add(term2);

        double relError = exactDeltaP.subtract(taylorDeltaP).abs().divide(p, MathContext.DECIMAL128).doubleValue();
        assertTrue(relError < 1e-5, "Taylor approximation relative error too high: " + relError);
    }

    @Test
    void invariant6_priceElasticityOfDemandConsistency() {
        BondSpec spec = new BondSpec(
                "PARVECTOR-ELAST-1", new BigDecimal("100.00"), new BigDecimal("0.07"), 2,
                LocalDate.of(2026, 1, 15), LocalDate.of(2031, 1, 15), LocalDate.of(2026, 3, 15),
                DayCountConvention.ACT_365F, BusinessDayConvention.MODIFIED_FOLLOWING, true,
                new BigDecimal("0.07"), null, Set.of(), List.of(), Map.of(),
                new DemandCurveSpec.LinearDemand(new BigDecimal("20000"), new BigDecimal("100"))
        );
        PricingResult res = engine.evaluate(spec);
        assertEquals(100.0, res.optimalClearingCleanPrice().doubleValue(), 1e-9);
        assertTrue(res.priceElasticityOfDemand().compareTo(BigDecimal.ZERO) < 0);
    }
}
