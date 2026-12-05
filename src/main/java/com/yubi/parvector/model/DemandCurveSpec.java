package com.yubi.parvector.model;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.math.BigDecimal;
import java.util.List;

/**
 * ParVector sealed specification of institutional demand regimes for price elasticity modeling.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = DemandCurveSpec.LinearDemand.class, name = "LINEAR"),
        @JsonSubTypes.Type(value = DemandCurveSpec.IsoelasticDemand.class, name = "ISOELASTIC"),
        @JsonSubTypes.Type(value = DemandCurveSpec.PiecewiseLiquidityTierDemand.class, name = "PIECEWISE")
})
public sealed interface DemandCurveSpec
        permits DemandCurveSpec.LinearDemand,
                DemandCurveSpec.IsoelasticDemand,
                DemandCurveSpec.PiecewiseLiquidityTierDemand {

    /**
     * Linear institutional demand Q(P) = max(0, interceptA - slopeB * P).
     */
    record LinearDemand(BigDecimal interceptA, BigDecimal slopeB) implements DemandCurveSpec {
        public LinearDemand {
            if (interceptA == null || slopeB == null || interceptA.compareTo(BigDecimal.ZERO) <= 0 || slopeB.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("LinearDemand requires positive interceptA and slopeB");
            }
        }
    }

    /**
     * Isoelastic demand Q(P) = scaleA * P^(-epsilon).
     */
    record IsoelasticDemand(BigDecimal scaleA, BigDecimal epsilon) implements DemandCurveSpec {
        public IsoelasticDemand {
            if (scaleA == null || epsilon == null || scaleA.compareTo(BigDecimal.ZERO) <= 0 || epsilon.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("IsoelasticDemand requires positive scaleA and epsilon");
            }
        }
    }

    /**
     * Piecewise linear order-book liquidity tiers ordered by ascending maxPrice.
     */
    record LiquidityTier(BigDecimal maxPrice, BigDecimal baseQuantity, BigDecimal marginalSlope) {}

    record PiecewiseLiquidityTierDemand(List<LiquidityTier> tiers) implements DemandCurveSpec {
        public PiecewiseLiquidityTierDemand {
            if (tiers == null || tiers.isEmpty()) {
                throw new IllegalArgumentException("PiecewiseLiquidityTierDemand requires at least one tier");
            }
            tiers = List.copyOf(tiers);
        }
    }
}
