package com.yubi.parvector.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * ParVector immutable output of deterministic bond valuation, risk sensitivities, and demand elasticity.
 */
public record PricingResult(
        String bondId,
        BigDecimal dirtyPrice,
        BigDecimal cleanPrice,
        BigDecimal accruedInterest,
        BigDecimal yieldToMaturity,
        BigDecimal yieldToWorst,
        BigDecimal macaulayDuration,
        BigDecimal modifiedDuration,
        BigDecimal convexity,
        BigDecimal dv01,
        BigDecimal priceElasticityOfDemand,
        BigDecimal yieldElasticityOfDemand,
        BigDecimal optimalClearingCleanPrice,
        BigDecimal optimalClearingYield,
        int solverIterations,
        String solverMethod,
        List<CashFlow> cashFlows
) {}
