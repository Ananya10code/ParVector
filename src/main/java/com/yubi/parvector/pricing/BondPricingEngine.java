package com.yubi.parvector.pricing;

import com.yubi.parvector.daycount.DayCountCalculator;
import com.yubi.parvector.model.BondSpec;
import com.yubi.parvector.model.CashFlow;
import com.yubi.parvector.model.PricingResult;
import com.yubi.parvector.risk.RiskAndElasticityEngine;
import com.yubi.parvector.schedule.CashFlowScheduleGenerator;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * ParVector deterministic bond pricing engine with DECIMAL128 precision, arbitrary fractional exponentiation,
 * and hybrid Newton-Raphson + Brent's Method Yield-to-Maturity / Yield-to-Worst solver.
 */
@Service
public class BondPricingEngine {

    private static final MathContext MC = DayCountCalculator.MC;
    private static final int OUTPUT_SCALE = 12;
    private static final BigDecimal TOLERANCE = new BigDecimal("1E-13");
    private static final int MAX_NEWTON_ITERATIONS = 60;

    private final CashFlowScheduleGenerator scheduleGenerator;
    private final RiskAndElasticityEngine riskEngine;

    public BondPricingEngine(CashFlowScheduleGenerator scheduleGenerator, RiskAndElasticityEngine riskEngine) {
        this.scheduleGenerator = scheduleGenerator;
        this.riskEngine = riskEngine;
    }

    public record SolveOutcome(BigDecimal yield, int iterations, String method) {}

    public PricingResult evaluate(BondSpec spec) {
        CashFlowScheduleGenerator.ScheduleBundle bundle = scheduleGenerator.generate(spec);
        List<CashFlow> flows = bundle.futureCashFlows();
        BigDecimal accrued = bundle.accruedInterest();
        int freq = spec.frequency() == 0 ? 1 : spec.frequency();

        if (flows.isEmpty()) {
            BigDecimal redemption = spec.faceValue();
            BigDecimal y = spec.yieldToMaturity() != null ? spec.yieldToMaturity() : BigDecimal.ZERO;
            var elasticity = riskEngine.computeElasticity(spec.demandCurve(), redemption, y, BigDecimal.ZERO);
            return new PricingResult(
                    spec.bondId(),
                    scale(redemption),
                    scale(redemption),
                    scale(BigDecimal.ZERO),
                    scale(y),
                    scale(y),
                    scale(BigDecimal.ZERO),
                    scale(BigDecimal.ZERO),
                    scale(BigDecimal.ZERO),
                    scale(BigDecimal.ZERO),
                    scale(elasticity.priceElasticity()),
                    scale(elasticity.yieldElasticity()),
                    scale(elasticity.optimalClearingPrice()),
                    scale(elasticity.optimalClearingYield()),
                    0,
                    "MATURED_T0",
                    flows
            );
        }

        BigDecimal ytm;
        BigDecimal dirtyPrice;
        BigDecimal cleanPrice;
        int iterations = 0;
        String solverMethod = "DIRECT_YIELD";

        if (spec.yieldToMaturity() != null) {
            ytm = spec.yieldToMaturity();
            dirtyPrice = computeDirtyPrice(flows, ytm, freq);
            cleanPrice = dirtyPrice.subtract(accrued, MC);
        } else if (spec.targetCleanPrice() != null) {
            cleanPrice = spec.targetCleanPrice();
            dirtyPrice = cleanPrice.add(accrued, MC);
            SolveOutcome solved = solveYieldForDirtyPrice(flows, dirtyPrice, freq);
            ytm = solved.yield();
            iterations = solved.iterations();
            solverMethod = solved.method();
            dirtyPrice = computeDirtyPrice(flows, ytm, freq);
            cleanPrice = dirtyPrice.subtract(accrued, MC);
        } else {
            throw new IllegalArgumentException("Either yieldToMaturity or targetCleanPrice must be specified");
        }

        BigDecimal ytw = computeYieldToWorst(spec, flows, dirtyPrice, freq, ytm);
        var risk = riskEngine.computeRiskMetrics(flows, dirtyPrice, ytm, freq);
        var elasticity = riskEngine.computeElasticity(spec.demandCurve(), cleanPrice, ytm, risk.modifiedDuration());

        return new PricingResult(
                spec.bondId(),
                scale(dirtyPrice),
                scale(cleanPrice),
                scale(accrued),
                scale(ytm),
                scale(ytw),
                scale(risk.macaulayDuration()),
                scale(risk.modifiedDuration()),
                scale(risk.convexity()),
                scale(risk.dv01()),
                scale(elasticity.priceElasticity()),
                scale(elasticity.yieldElasticity()),
                scale(elasticity.optimalClearingPrice()),
                scale(elasticity.optimalClearingYield()),
                iterations,
                solverMethod,
                flows
        );
    }

    public BigDecimal computeDirtyPrice(List<CashFlow> flows, BigDecimal yield, int freq) {
        BigDecimal fDec = BigDecimal.valueOf(freq);
        BigDecimal base = BigDecimal.ONE.add(yield.divide(fDec, MC), MC);
        if (base.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ArithmeticException("Yield causes non-positive compounding base: " + yield);
        }

        BigDecimal pvSum = BigDecimal.ZERO;
        for (CashFlow cf : flows) {
            BigDecimal periods = cf.yearFractionFromSettlement().multiply(fDec, MC);
            BigDecimal discountFactor = powDecimal(base, periods.negate(MC));
            pvSum = pvSum.add(cf.totalAmount().multiply(discountFactor, MC), MC);
        }
        return pvSum;
    }

    public BigDecimal computePriceDerivative(List<CashFlow> flows, BigDecimal yield, int freq) {
        BigDecimal fDec = BigDecimal.valueOf(freq);
        BigDecimal base = BigDecimal.ONE.add(yield.divide(fDec, MC), MC);
        BigDecimal derivSum = BigDecimal.ZERO;

        for (CashFlow cf : flows) {
            BigDecimal t = cf.yearFractionFromSettlement();
            BigDecimal exponent = t.multiply(fDec, MC).add(BigDecimal.ONE, MC).negate(MC);
            BigDecimal term = cf.totalAmount().multiply(t, MC).multiply(powDecimal(base, exponent), MC);
            derivSum = derivSum.subtract(term, MC);
        }
        return derivSum;
    }

    public SolveOutcome solveYieldForDirtyPrice(List<CashFlow> flows, BigDecimal targetDirtyPrice, int freq) {
        BigDecimal y = new BigDecimal("0.06");
        BigDecimal minBound = new BigDecimal("-0.95");
        BigDecimal maxBound = new BigDecimal("10.00");

        for (int iter = 1; iter <= MAX_NEWTON_ITERATIONS; iter++) {
            BigDecimal price = computeDirtyPrice(flows, y, freq);
            BigDecimal diff = price.subtract(targetDirtyPrice, MC);
            if (diff.abs().compareTo(TOLERANCE) <= 0) {
                return new SolveOutcome(y, iter, "NEWTON_RAPHSON");
            }

            BigDecimal deriv = computePriceDerivative(flows, y, freq);
            if (deriv.abs().compareTo(new BigDecimal("1E-18")) < 0) {
                break;
            }

            BigDecimal nextY = y.subtract(diff.divide(deriv, MC), MC);
            if (nextY.compareTo(minBound) <= 0 || nextY.compareTo(maxBound) >= 0) {
                break;
            }
            if (nextY.subtract(y, MC).abs().compareTo(TOLERANCE) <= 0) {
                return new SolveOutcome(nextY, iter, "NEWTON_RAPHSON");
            }
            y = nextY;
        }

        return solveWithBrent(flows, targetDirtyPrice, freq, minBound, maxBound);
    }

    private SolveOutcome solveWithBrent(
            List<CashFlow> flows,
            BigDecimal targetDirtyPrice,
            int freq,
            BigDecimal lower,
            BigDecimal upper
    ) {
        double a = lower.doubleValue();
        double b = upper.doubleValue();
        double fa = objectiveDouble(flows, targetDirtyPrice, freq, a);
        double fb = objectiveDouble(flows, targetDirtyPrice, freq, b);

        if (fa * fb > 0) {
            for (double high : new double[]{25.0, 100.0, 500.0}) {
                b = high;
                fb = objectiveDouble(flows, targetDirtyPrice, freq, b);
                if (fa * fb <= 0) break;
            }
        }

        double c = a;
        double fc = fa;
        double d = b - a;
        double e = d;
        double tol = 1e-14;

        for (int iter = 1; iter <= 120; iter++) {
            if ((fb > 0 && fc > 0) || (fb < 0 && fc < 0)) {
                c = a;
                fc = fa;
                d = b - a;
                e = d;
            }
            if (Math.abs(fc) < Math.abs(fb)) {
                a = b;
                b = c;
                c = a;
                fa = fb;
                fb = fc;
                fc = fa;
            }

            double tol1 = 2.0 * 2.22e-16 * Math.abs(b) + 0.5 * tol;
            double xm = 0.5 * (c - b);

            if (Math.abs(xm) <= tol1 || fb == 0.0) {
                BigDecimal refined = polishWithBigDecimal(flows, targetDirtyPrice, freq, BigDecimal.valueOf(b));
                return new SolveOutcome(refined, iter, "HYBRID_BRENT_DEC128");
            }

            if (Math.abs(e) >= tol1 && Math.abs(fa) > Math.abs(fb)) {
                double s = fb / fa;
                double p, q;
                if (a == c) {
                    p = 2.0 * xm * s;
                    q = 1.0 - s;
                } else {
                    q = fa / fc;
                    double r = fb / fc;
                    p = s * (2.0 * xm * q * (q - r) - (b - a) * (r - 1.0));
                    q = (q - 1.0) * (r - 1.0) * (s - 1.0);
                }
                if (p > 0) q = -q;
                p = Math.abs(p);
                double min1 = 3.0 * xm * q - Math.abs(tol1 * q);
                double min2 = Math.abs(e * q);
                if (2.0 * p < Math.min(min1, min2)) {
                    e = d;
                    d = p / q;
                } else {
                    d = xm;
                    e = d;
                }
            } else {
                d = xm;
                e = d;
            }
            a = b;
            fa = fb;
            b += (Math.abs(d) > tol1) ? d : (xm >= 0 ? tol1 : -tol1);
            fb = objectiveDouble(flows, targetDirtyPrice, freq, b);
        }

        BigDecimal refined = polishWithBigDecimal(flows, targetDirtyPrice, freq, BigDecimal.valueOf(b));
        return new SolveOutcome(refined, 120, "HYBRID_BRENT_DEC128");
    }

    private double objectiveDouble(List<CashFlow> flows, BigDecimal targetDirty, int freq, double y) {
        return computeDirtyPrice(flows, BigDecimal.valueOf(y), freq).subtract(targetDirty, MC).doubleValue();
    }

    private BigDecimal polishWithBigDecimal(List<CashFlow> flows, BigDecimal targetDirty, int freq, BigDecimal seed) {
        BigDecimal y = seed;
        for (int i = 0; i < 6; i++) {
            BigDecimal diff = computeDirtyPrice(flows, y, freq).subtract(targetDirty, MC);
            if (diff.abs().compareTo(TOLERANCE) <= 0) break;
            BigDecimal deriv = computePriceDerivative(flows, y, freq);
            if (deriv.abs().compareTo(new BigDecimal("1E-20")) < 0) break;
            y = y.subtract(diff.divide(deriv, MC), MC);
        }
        return y;
    }

    private BigDecimal computeYieldToWorst(
            BondSpec spec,
            List<CashFlow> flows,
            BigDecimal dirtyPrice,
            int freq,
            BigDecimal ytm
    ) {
        if (spec.callSchedule().isEmpty()) {
            return ytm;
        }
        BigDecimal worstYield = ytm;
        for (int i = 0; i < flows.size(); i++) {
            CashFlow cf = flows.get(i);
            if (cf.callableDate()) {
                List<CashFlow> truncated = new ArrayList<>(i + 1);
                for (int j = 0; j < i; j++) {
                    truncated.add(flows.get(j));
                }
                truncated.add(new CashFlow(
                        cf.accrualStart(), cf.accrualEnd(), cf.paymentDate(),
                        cf.couponAmount(), cf.callPrice(), cf.yearFractionFromSettlement(),
                        true, cf.callPrice()
                ));
                BigDecimal ytc = solveYieldForDirtyPrice(truncated, dirtyPrice, freq).yield();
                if (ytc.compareTo(worstYield) < 0) {
                    worstYield = ytc;
                }
            }
        }
        return worstYield;
    }

    public static BigDecimal powDecimal(BigDecimal base, BigDecimal exponent) {
        if (exponent.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ONE;
        }
        if (base.compareTo(BigDecimal.ONE) == 0) {
            return BigDecimal.ONE;
        }
        try {
            int intExp = exponent.intValueExact();
            if (Math.abs(intExp) <= 500) {
                return base.pow(intExp, MC);
            }
        } catch (ArithmeticException ignored) {
        }

        BigDecimal lnBase = lnDecimal128(base);
        BigDecimal product = lnBase.multiply(exponent, MC);
        return expDecimal128(product);
    }

    private static BigDecimal lnDecimal128(BigDecimal x) {
        if (x.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ArithmeticException("ln undefined for non-positive argument: " + x);
        }
        double seed = Math.log(x.doubleValue());
        BigDecimal y = BigDecimal.valueOf(seed);
        for (int i = 0; i < 4; i++) {
            BigDecimal expY = expDecimal128(y);
            BigDecimal diff = x.subtract(expY, MC).divide(expY, MC);
            y = y.add(diff, MC);
            if (diff.abs().compareTo(new BigDecimal("1E-32")) < 0) break;
        }
        return y;
    }

    private static BigDecimal expDecimal128(BigDecimal x) {
        if (x.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ONE;
        }
        int reductions = 0;
        BigDecimal scaled = x;
        BigDecimal half = new BigDecimal("0.5");
        while (scaled.abs().compareTo(half) > 0) {
            scaled = scaled.multiply(half, MC);
            reductions++;
        }

        BigDecimal sum = BigDecimal.ONE;
        BigDecimal term = BigDecimal.ONE;
        for (int n = 1; n <= 45; n++) {
            term = term.multiply(scaled, MC).divide(BigDecimal.valueOf(n), MC);
            sum = sum.add(term, MC);
            if (term.abs().compareTo(new BigDecimal("1E-34")) < 0) {
                break;
            }
        }

        for (int i = 0; i < reductions; i++) {
            sum = sum.multiply(sum, MC);
        }
        return sum;
    }

    public static BigDecimal scale(BigDecimal value) {
        return value.setScale(OUTPUT_SCALE, RoundingMode.HALF_EVEN);
    }
}
