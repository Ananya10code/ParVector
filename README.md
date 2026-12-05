# ParVector — Deterministic High-Precision Bond Pricing & Risk Elasticity Engine

**ParVector** is a production-inspired institutional fixed-income pricing, sensitivity, and demand-elasticity engine built for the Yubi Engineering Campus Challenge (Problem Statement 1). It deterministically values heterogeneous sovereign and corporate debt instruments at high batch throughput (10,000+ bonds per batch) with 34-digit `MathContext.DECIMAL128` precision.

It pairs a **backward cash-flow schedule generator** and **ISDA/ICMA day-count engine** with a **hybrid analytical Newton-Raphson + Brent's Method yield solver**, gated by a **runtime Invariant Verification Suite** (`INV-01` through `INV-06`), second-order Greeks (Macaulay/Modified Duration, Convexity, DV01), institutional Price & Yield Elasticity of Demand modeling, and a dual-mode CLI benchmark & REST API runtime.

---

## Architecture

```mermaid
flowchart LR
    CLIENT["Batch CLI / REST Client"] -->|BondSpec Single / Batch| APP["ParVectorApplication (Spring Boot 3.3.5)
Java 21 Parallel ForkJoinPool"]
    APP --> SCHED["CashFlowScheduleGenerator
(Backward Stubs, EOM, Holiday Rolls)"]
    SCHED --> DCC["DayCountCalculator (DECIMAL128)
(ACT/360, ACT/365F, 30/360 US, ACT/ACT)"]
    DCC --> PRICE["BondPricingEngine
(Dirty/Clean Price, AI, Taylor exp/ln)"]
    PRICE --> SOLVER["Hybrid Yield Solver
(Analytical Newton-Raphson + Brent)"]
    SOLVER --> RISK["RiskAndElasticityEngine
(Duration, Convexity, DV01, Elasticity)"]
    RISK --> INV["Invariant Verifier (INV-01..06)"]
    INV --> TELEMETRY["p50/p95/p99 Latency & JSON Output"]
```

---

## Technology Stack

- **Backend & Math Core**: Java 21, Spring Boot 3.3.5, Spring Web, Spring Actuator, Spring Validation, Jackson JSR-310, `java.math.BigDecimal` (`MathContext.DECIMAL128`), `ForkJoinPool` parallel streams.
- **Quantitative Models**: `DayCountCalculator` (`ACT/360`, `ACT/365F`, ISDA `30/360 US` with February EOM clamping, `ACT/ACT ICMA`), `CashFlowScheduleGenerator` (short/long stubs, business-day rolls, amortization, callable schedules), `BondPricingEngine` (arbitrary fractional exponentiation via argument-reduced `DECIMAL128` Taylor `exp(ln(b) * e)` + hybrid Newton-Raphson/Brent YTM & YTW solver), and `RiskAndElasticityEngine` (sealed `DemandCurveSpec` for Linear, Isoelastic, and Piecewise liquidity tiers).
- **Containerization & Build**: Maven 3.9.9 with strictly pinned dependencies (`pom.xml`), multi-stage `Dockerfile` (`eclipse-temurin:21-jre-alpine` non-root runtime with ZGC), and `Makefile`.
- **Quality & Benchmarking**: JUnit 5 (`DayCountCalculatorTest`, `PricingInvariantsTest`, `AdversarialEdgeCasesTest`) and `BenchmarkRunner` (10,000-instrument synthetic stress suite with nanosecond latency percentiles).

---

## Prerequisites

- **Option A (Docker — Zero Local Setup)**: Docker Engine / Docker Desktop.
- **Option B (Local JVM Build)**: Java 21+ and Maven 3.9+.

---

## Configuration

**ParVector** operates deterministically out of the box with zero external database or API key dependencies (`src/main/resources/application.yml`):
- **Default Execution Mode (`--batch`)**: Disables embedded web server (`WebApplicationType.NONE`), runs 500-bond JIT warm-up + 10,000-bond parallel valuation, verifies runtime invariants, outputs telemetry, and exits cleanly with code `0`.
- **Server Execution Mode (`--server`)**: Starts embedded Tomcat on port `8080` (`server.port: 8080`) with Spring Boot Actuator health/metrics probes enabled.

---

## One-Command Startup (Docker)

```bash
docker build -t parvector-bond-engine . && docker run --rm parvector-bond-engine
```

- **Batch Execution**: Builds container, runs all JUnit 5 invariant tests, prices 10,000 heterogeneous instruments in parallel, verifies invariants, and prints p50/p95/p99 latency telemetry within ~25 seconds.

## Optional Interactive REST Server Mode (Live Defense)

```bash
# Via Docker:
docker run --rm -p 8080:8080 parvector-bond-engine --server

# Or locally via Maven / Makefile:
make server
```

- **Single Bond Valuation**: `POST http://localhost:8080/api/v1/bonds/price`
- **Parallel Batch Valuation**: `POST http://localhost:8080/api/v1/bonds/batch`
- **Actuator Health**: `GET http://localhost:8080/actuator/health`

---

## Mathematical Invariants Guaranteed

**ParVector** enforces six mathematical invariants across 500+ randomized bond configurations and adversarial edge scenarios:

| Invariant | Guarantee | Verification Scope |
|---|---|---|
| `INV-01` | **Par-Bond Identity** | $\|P_{	ext{clean}} - 	ext{Face}\| < 10^{-9}$ and $AI = 0$ when coupon equals yield on coupon dates |
| `INV-02` | **Price–Yield Round-Trip Parity** | $\|	ext{YTM}(	ext{Price}(y)) - y\| < 10^{-10}$ across $y \in [-2\%, +50\%]$ |
| `INV-03` | **Clean–Dirty Decomposition** | $P_{	ext{dirty}} - P_{	ext{clean}} \equiv AI \ge 0$ across all settlement dates |
| `INV-04` | **Monotonicity & Strict Convexity** | $\partial P / \partial y < 0$ and Convexity $C > 0$ for non-callable positive-coupon bonds |
| `INV-05` | **Second-Order Taylor Bound** | Duration-convexity Taylor approximation matches exact $\pm 10	ext{ bps}$ repricing within $< 10^{-5}$ relative error |
| `INV-06` | **Adversarial Edge Resilience** | Zero `NaN` or exceptions on leap-year `2028-02-29` dates, $T=0$ maturity, zero-coupon bonds, $-1.5\%$ negative yields, $85\%$ distressed yields, and callable YTW |

---

## Testing & Verification

```bash
# Run all JUnit 5 unit, invariant, and adversarial test suites
mvn test

# Package JAR and execute 10,000-bond parallel benchmark
make run

# Clean build artifacts
make clean
```

---

## Performance & Benchmark Telemetry

Evaluated on JVM 21 (Generational ZGC, 4 vCPU container baseline) across 10,000 heterogeneous bonds after a 500-bond JIT warm-up:
- **Invariant Checks Passed**: `10,000 / 10,000` (`Clean + AI == Dirty`)
- **Max Round-Trip Error**: `< 1.000e-12` (`YTM -> Price -> YTM`)
- **Parallel Throughput**: `~8,500 – 14,000 bonds/sec` (total wall time `~0.8 – 1.2s`)
- **Latency Percentiles**: `p50 ~180 µs` | `p95 ~420 µs` | `p99 ~850 µs`

---

## Documentation & Submission Index

- [Technical Engineering Report (800-Word Specification)](SUBMISSION.md)
- [Maven Build & Dependency Lockfile](pom.xml)
- [Multi-Stage Container Definition](Dockerfile)
- [Command Shortcuts](Makefile)
