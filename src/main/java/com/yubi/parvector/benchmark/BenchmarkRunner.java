package com.yubi.parvector.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.yubi.parvector.model.*;
import com.yubi.parvector.pricing.BondPricingEngine;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * ParVector deterministic synthetic portfolio generator and nanosecond latency benchmark harness.
 */
@Component
public class BenchmarkRunner {

    private final BondPricingEngine pricingEngine;
    private final ObjectMapper objectMapper;

    public BenchmarkRunner(BondPricingEngine pricingEngine, ObjectMapper objectMapper) {
        this.pricingEngine = pricingEngine;
        this.objectMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
    }

    public record BenchmarkReport(
            String engineName,
            int portfolioSize,
            int warmUpCount,
            int invariantChecksPassed,
            long totalWallTimeMs,
            double throughputBondsPerSec,
            double latencyP50Micros,
            double latencyP95Micros,
            double latencyP99Micros,
            double maxRoundTripError,
            List<PricingResult> sampleResults
    ) {}

    public BenchmarkReport runDefaultSuite() {
        List<BondSpec> warmup = generateSyntheticPortfolio(500, 101L);
        warmup.parallelStream().forEach(pricingEngine::evaluate);

        int portfolioSize = 10_000;
        List<BondSpec> portfolio = generateSyntheticPortfolio(portfolioSize, 2026L);

        long[] latenciesNanos = new long[portfolioSize];
        PricingResult[] results = new PricingResult[portfolioSize];

        long wallStart = System.nanoTime();
        java.util.stream.IntStream.range(0, portfolioSize).parallel().forEach(i -> {
            long t0 = System.nanoTime();
            results[i] = pricingEngine.evaluate(portfolio.get(i));
            latenciesNanos[i] = System.nanoTime() - t0;
        });
        long wallEnd = System.nanoTime();

        long totalWallMs = Math.max(1L, (wallEnd - wallStart) / 1_000_000L);
        double throughput = (portfolioSize * 1_000_000_000.0) / (wallEnd - wallStart);

        Arrays.sort(latenciesNanos);
        double p50Us = latenciesNanos[(int) (portfolioSize * 0.50)] / 1_000.0;
        double p95Us = latenciesNanos[(int) (portfolioSize * 0.95)] / 1_000.0;
        double p99Us = latenciesNanos[(int) (portfolioSize * 0.99)] / 1_000.0;

        int passed = 0;
        double maxRoundTripErr = 0.0;
        for (int i = 0; i < portfolioSize; i++) {
            PricingResult r = results[i];
            BigDecimal recomputedDirty = r.cleanPrice().add(r.accruedInterest());
            if (recomputedDirty.subtract(r.dirtyPrice()).abs().compareTo(new BigDecimal("1E-10")) <= 0) {
                passed++;
            }
            if (i < 250 && !r.cashFlows().isEmpty()) {
                BondSpec input = portfolio.get(i);
                BondSpec inverseSpec = new BondSpec(
                        input.bondId() + "-INV", input.faceValue(), input.couponRate(), input.frequency(),
                        input.issueDate(), input.maturityDate(), input.settlementDate(),
                        input.dayCountConvention(), input.businessDayConvention(), input.endOfMonth(),
                        null, r.cleanPrice(), input.holidays(), input.amortizationSchedule(),
                        input.callSchedule(), input.demandCurve()
                );
                PricingResult invRes = pricingEngine.evaluate(inverseSpec);
                double err = invRes.yieldToMaturity().subtract(r.yieldToMaturity()).abs().doubleValue();
                if (err > maxRoundTripErr) {
                    maxRoundTripErr = err;
                }
            }
        }

        BenchmarkReport report = new BenchmarkReport(
                "ParVector",
                portfolioSize,
                warmup.size(),
                passed,
                totalWallMs,
                Math.round(throughput * 100.0) / 100.0,
                Math.round(p50Us * 100.0) / 100.0,
                Math.round(p95Us * 100.0) / 100.0,
                Math.round(p99Us * 100.0) / 100.0,
                maxRoundTripErr,
                List.of(results[0], results[1], results[2])
        );

        printReport(report);
        return report;
    }

    public List<BondSpec> generateSyntheticPortfolio(int count, long seed) {
        Random rng = new Random(seed);
        DayCountConvention[] conventions = DayCountConvention.values();
        BusinessDayConvention[] bdcValues = BusinessDayConvention.values();
        int[] frequencies = {1, 2, 4, 12, 0};
        Set<LocalDate> holidays = Set.of(
                LocalDate.of(2026, 1, 26),
                LocalDate.of(2026, 8, 15),
                LocalDate.of(2026, 10, 2),
                LocalDate.of(2026, 12, 25)
        );

        List<BondSpec> specs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int tenorYears = 1 + rng.nextInt(15);
            int settleOffsetDays = rng.nextInt(250);
            LocalDate issueDate = LocalDate.of(2025, 1, 15).plusDays(rng.nextInt(180));
            LocalDate maturityDate = issueDate.plusYears(tenorYears);
            LocalDate settlementDate = issueDate.plusDays(settleOffsetDays);
            if (!settlementDate.isBefore(maturityDate)) {
                settlementDate = issueDate;
            }

            int freq = frequencies[i % frequencies.length];
            BigDecimal coupon = freq == 0
                    ? BigDecimal.ZERO
                    : BigDecimal.valueOf(0.03 + rng.nextDouble() * 0.08).setScale(4, RoundingMode.HALF_UP);
            BigDecimal ytm = BigDecimal.valueOf(0.02 + rng.nextDouble() * 0.12).setScale(6, RoundingMode.HALF_UP);

            DemandCurveSpec demand = (i % 2 == 0)
                    ? new DemandCurveSpec.LinearDemand(new BigDecimal("10000"), new BigDecimal("60"))
                    : new DemandCurveSpec.IsoelasticDemand(new BigDecimal("500000"), new BigDecimal("1.85"));

            specs.add(new BondSpec(
                    String.format("PARVECTOR-BOND-%05d", i + 1),
                    new BigDecimal("100.00"),
                    coupon,
                    freq,
                    issueDate,
                    maturityDate,
                    settlementDate,
                    conventions[i % conventions.length],
                    bdcValues[i % bdcValues.length],
                    true,
                    ytm,
                    null,
                    holidays,
                    List.of(),
                    Map.of(),
                    demand
            ));
        }
        return specs;
    }

    private void printReport(BenchmarkReport report) {
        try {
            System.out.println("=========================================================================");
            System.out.println(" PARVECTOR — HIGH-PRECISION BOND PRICING ENGINE BENCHMARK & INVARIANTS   ");
            System.out.println("=========================================================================");
            System.out.printf(" Engine               : %s (Java 21 DECIMAL128)%n", report.engineName());
            System.out.printf(" Portfolio Size       : %,d heterogeneous instruments%n", report.portfolioSize());
            System.out.printf(" Invariants Verified  : %,d / %,d passed (Clean + AI == Dirty)%n",
                    report.invariantChecksPassed(), report.portfolioSize());
            System.out.printf(" Max Round-Trip Error : %.3e (YTM -> Price -> YTM)%n", report.maxRoundTripError());
            System.out.printf(" Total Wall Time      : %d ms%n", report.totalWallTimeMs());
            System.out.printf(" Parallel Throughput  : %,.2f bonds/sec%n", report.throughputBondsPerSec());
            System.out.printf(" Latency Percentiles  : p50 = %.2f us | p95 = %.2f us | p99 = %.2f us%n",
                    report.latencyP50Micros(), report.latencyP95Micros(), report.latencyP99Micros());
            System.out.println("-------------------------------------------------------------------------");
            System.out.println(" ParVector Sample Valuation Telemetry (First 2 Bonds):");
            System.out.println(objectMapper.writeValueAsString(report.sampleResults().subList(0, 2)));
            System.out.println("=========================================================================");
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize ParVector benchmark report", e);
        }
    }
}
