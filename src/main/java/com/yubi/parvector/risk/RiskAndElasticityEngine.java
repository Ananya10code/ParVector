package com.yubi.parvector.risk;

import com.yubi.parvector.daycount.DayCountCalculator;
import com.yubi.parvector.model.CashFlow;
import com.yubi.parvector.model.DemandCurveSpec;
import com.yubi.parvector.pricing.BondPricingEngine;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;

/**
 * ParVector risk sensitivity and institutional Price & Yield Elasticity of Demand engine.
 */
@Component
public class RiskAndElasticityEngine {

    private static final MathContext MC = DayCountCalculator.MC;
    private static final BigDecimal BPS_1 = new BigDecimal("0.0001");

    public record RiskMetrics(
            BigDecimal macaulayDuration,
            BigDecimal modifiedDuration,
            BigDecimal convexity,
            BigDecimal dv01
    ) {}

    public record ElasticityMetrics(
            BigDecimal priceElasticity,
            BigDecimal yieldElasticity,
            BigDecimal optimalClearingPrice,
            BigDecimal optimalClearingYield
    ) {}

    public RiskMetrics computeRiskMetrics(
            List<CashFlow> flows,
            BigDecimal dirtyPrice,
            BigDecimal yield,
            int freq
    ) {
        if (flows.isEmpty() || dirtyPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return new RiskMetrics(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        BigDecimal fDec = BigDecimal.valueOf(freq);
        BigDecimal onePlusYOverF = BigDecimal.ONE.add(yield.divide(fDec, MC), MC);

        BigDecimal weightedTimeSum = BigDecimal.ZERO;
        BigDecimal convexityWeightedSum = BigDecimal.ZERO;

        for (CashFlow cf : flows) {
            BigDecimal t = cf.yearFractionFromSettlement();
            BigDecimal periods = t.multiply(fDec, MC);
            BigDecimal df = BondPricingEngine.powDecimal(onePlusYOverF, periods.negate(MC));
            BigDecimal pv = cf.totalAmount().multiply(df, MC);

            weightedTimeSum = weightedTimeSum.add(t.multiply(pv, MC), MC);
            BigDecimal tPlusInvF = t.add(BigDecimal.ONE.divide(fDec, MC), MC);
            convexityWeightedSum = convexityWeightedSum.add(pv.multiply(t, MC).multiply(tPlusInvF, MC), MC);
        }

        BigDecimal macDuration = weightedTimeSum.divide(dirtyPrice, MC);
        BigDecimal modDuration = macDuration.divide(onePlusYOverF, MC);
        BigDecimal denom = dirtyPrice.multiply(onePlusYOverF.pow(2, MC), MC);
        BigDecimal convexity = convexityWeightedSum.divide(denom, MC);
        BigDecimal dv01 = modDuration.multiply(dirtyPrice, MC).multiply(BPS_1, MC);

        return new RiskMetrics(macDuration, modDuration, convexity, dv01);
    }

    public ElasticityMetrics computeElasticity(
            DemandCurveSpec spec,
            BigDecimal cleanPrice,
            BigDecimal yield,
            BigDecimal modDuration
    ) {
        if (spec == null || cleanPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return new ElasticityMetrics(BigDecimal.ZERO, BigDecimal.ZERO, cleanPrice, yield);
        }

        BigDecimal priceElasticity;
        BigDecimal optimalPrice;

        if (spec instanceof DemandCurveSpec.LinearDemand linear) {
            BigDecimal q = linear.interceptA().subtract(linear.slopeB().multiply(cleanPrice, MC), MC);
            if (q.compareTo(new BigDecimal("1E-12")) <= 0) {
                priceElasticity = new BigDecimal("-999.0");
            } else {
                priceElasticity = linear.slopeB().multiply(cleanPrice, MC).negate(MC).divide(q, MC);
            }
            optimalPrice = linear.interceptA().divide(BigDecimal.TWO.multiply(linear.slopeB(), MC), MC);

        } else if (spec instanceof DemandCurveSpec.IsoelasticDemand iso) {
            priceElasticity = iso.epsilon().negate(MC);
            optimalPrice = cleanPrice;

        } else if (spec instanceof DemandCurveSpec.PiecewiseLiquidityTierDemand piecewise) {
            DemandCurveSpec.LiquidityTier activeTier = piecewise.tiers().getLast();
            for (DemandCurveSpec.LiquidityTier tier : piecewise.tiers()) {
                if (cleanPrice.compareTo(tier.maxPrice()) <= 0) {
                    activeTier = tier;
                    break;
                }
            }
            BigDecimal q = activeTier.baseQuantity().subtract(activeTier.marginalSlope().multiply(cleanPrice, MC), MC);
            if (q.compareTo(new BigDecimal("1E-12")) <= 0) {
                priceElasticity = new BigDecimal("-999.0");
            } else {
                priceElasticity = activeTier.marginalSlope().multiply(cleanPrice, MC).negate(MC).divide(q, MC);
            }
            optimalPrice = activeTier.marginalSlope().compareTo(BigDecimal.ZERO) > 0
                    ? activeTier.baseQuantity().divide(BigDecimal.TWO.multiply(activeTier.marginalSlope(), MC), MC)
                    : cleanPrice;
        } else {
            priceElasticity = BigDecimal.ZERO;
            optimalPrice = cleanPrice;
        }

        BigDecimal yieldElasticity = priceElasticity.multiply(modDuration.negate(MC), MC).multiply(yield, MC);
        BigDecimal deltaP = optimalPrice.subtract(cleanPrice, MC);
        BigDecimal approxDeltaY = modDuration.compareTo(BigDecimal.ZERO) > 0
                ? deltaP.negate(MC).divide(cleanPrice.multiply(modDuration, MC), MC)
                : BigDecimal.ZERO;
        BigDecimal optimalYield = yield.add(approxDeltaY, MC);

        return new ElasticityMetrics(priceElasticity, yieldElasticity, optimalPrice, optimalYield);
    }
}
