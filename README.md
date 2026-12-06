# BondForge — High-Precision Bond Pricing Engine

## 1. What BondForge Is
BondForge is a deterministic, cash-flow-centric fixed-income pricing engine written in pure Java 21 for Problem 1 of the Yubi Campus Challenge. Given bond contract terms, settlement rules, and either a yield, a clean price, or a zero-rate curve, it generates cash-flow schedules, prices bullet and zero-coupon bonds, solves yield-to-maturity (YTM), computes analytic and effective risk metrics and elasticity, processes messy CSV batches in parallel, and is verified against QuantLib 1.36.

## 2. Quick Start
**Prerequisites**: Docker (required). `make` is optional; plain Docker commands are provided below. No local JDK 21, Maven, or Python/QuantLib installation is required.

- **With `make` (Linux/macOS/WSL)**:
  ```sh
  make run
  ```
- **Plain Docker (Linux/macOS)**:
  ```sh
  docker build -t bondforge:1.0.0 . && docker run --rm -v "$(pwd)/data:/app/data:ro" -v "$(pwd)/config:/app/config:ro" -v "$(pwd)/out:/app/out" bondforge:1.0.0 selfcheck
  ```
- **Plain Docker (Windows PowerShell)**:
  ```powershell
  docker build -t bondforge:1.0.0 .; docker run --rm -v "${PWD}/data:/app/data:ro" -v "${PWD}/config:/app/config:ro" -v "${PWD}/out:/app/out" bondforge:1.0.0 selfcheck
  ```

`make run` (`selfcheck`) runs the bundled sample batch (`47` rows), generates a `50,000`-row seeded stress CSV (`seed=42`, 2% invalid rate), processes it with `8` threads and `1` thread to verify identical SHA-256 result digests, verifies all `320` QuantLib 1.36 golden cases, prints `PASS`/`FAIL`, and exits by itself (`0` on pass). Expected final lines:
```text
[Stress (8 threads)] total=50000 priced=47038 warned=1980 rejected=982 ... digest=893b4edfe5ad75c6...
[Stress (1 thread)] total=50000 priced=47038 warned=1980 rejected=982 ... digest=893b4edfe5ad75c6...
...
SELFCHECK PASS
```

## 3. Other Commands

| Task | `make` | Plain Docker (PowerShell / Bash) |
|---|---|---|
| Full test suite (183 tests) | `make test` | `docker build --target test-builder -t bondforge-test:1.0.0 .` then `docker run --rm bondforge-test:1.0.0 mvn -q test` |
| Latency & scaling benchmarks | `make bench` | `docker run --rm bondforge:1.0.0 bench all` |
| Regenerate QuantLib golden CSV | `make golden` | `docker build -f scripts/Dockerfile.golden -t bondforge-golden:1.0.0 .` then `docker run --rm -v "${PWD}/data:/app/data" bondforge-golden:1.0.0` |
| Clean local artifacts & images | `make clean` | `rm -rf target out` and `docker rmi -f bondforge:1.0.0 bondforge-test:1.0.0` |

## 4. CLI Reference
Run any command via `docker run --rm bondforge:1.0.0 <command> [flags]` (mount `-v "${PWD}/out:/app/out"` when writing files):

- **`selfcheck`**: End-to-end sample, 50k 1T/8T determinism check, and 320-case QuantLib parity check:
  ```powershell
  docker run --rm bondforge:1.0.0 selfcheck
  ```
- **`schedule`**: Generate and print a cash-flow schedule table:
  ```powershell
  docker run --rm bondforge:1.0.0 schedule --issue 2020-01-15 --maturity 2025-01-15 --freq SEMI_ANNUAL --day-count "30/360 US" --bdc UNADJUSTED --coupon-pct 5.0
  ```
- **`price`**: Price a single bond from yield, clean price, or curve (5y 5% par bond returns `Clean=100.00000000`, `ModDur=4.376032 yr`; 5y 4% zero-coupon returns `Clean=82.19271068`):
  ```powershell
  docker run --rm bondforge:1.0.0 price --issue 2020-01-15 --maturity 2025-01-15 --settle 2020-01-15 --freq SEMI_ANNUAL --day-count "ACT/ACT ICMA" --bdc UNADJUSTED --coupon-pct 5.0 --yield-pct 5.0
  docker run --rm bondforge:1.0.0 price --issue 2020-01-15 --maturity 2025-01-15 --settle 2020-01-15 --freq ZERO --day-count "30/360 US" --bdc UNADJUSTED --coupon-pct 0.0 --yield-pct 4.0
  ```
- **`batch`**: Validate and price a CSV file in parallel:
  ```powershell
  docker run --rm -v "${PWD}/out:/app/out" bondforge:1.0.0 batch --bonds data/sample/bonds_sample.csv --curve data/sample/curve_sample.csv --out out/sample
  ```
- **`gen-data`**: Generate a synthetic seeded CSV with controlled invalid rows:
  ```powershell
  docker run --rm -v "${PWD}/out:/app/out" bondforge:1.0.0 gen-data --n 50000 --seed 42 --invalid-rate 0.02 --out out/stress_50000.csv
  ```
- **`verify`**: Verify QuantLib 1.36 golden parity:
  ```powershell
  docker run --rm bondforge:1.0.0 verify --golden data/golden/golden_prices.csv
  ```
- **`elasticity`**: Compute arc midpoint and log-log OLS demand elasticity from a price/quantity CSV:
  ```powershell
  docker run --rm bondforge:1.0.0 elasticity --observations data/sample/demand_observations.csv
  ```
- **`bench`**: Run warm latency and scaling benchmarks (`schedule`, `price`, `ytm`, or `all`):
  ```powershell
  docker run --rm bondforge:1.0.0 bench all
  ```

## 5. Input CSV Schema
- **Required columns**: `bond_id`, `coupon_rate_pct`, `issue_date`, `maturity_date`, plus `settlement_date` (or `trade_date` with optional `settlement_lag`), and pricing input (`market_yield_pct`, `clean_price`, or `--curve`).
- **Optional columns & defaults** (`config/column_aliases.properties`): `isin` (optional), `face_value` (`100`), `first_coupon_date` (null), `settlement_lag` (`0`), `frequency` (`SEMI_ANNUAL`), `day_count` (`30/360 US`), `business_day_convention` (`MODIFIED_FOLLOWING`), `calendar` (`WEEKENDS`), `eom` (`false`), `pricing_mode` (inferred), `spread_bps` (`0`).
- **Header aliases & mapping**: Case-insensitive headers ignoring `_`, `-`, and spaces via `config/column_aliases.properties` (e.g. `coupon`/`couponrate` -> `coupon_rate_pct`, `ytm`/`yield` -> `market_yield_pct`, `price` -> `clean_price`), or custom `--mapping <file>` (`header=canonical`).
- **Pricing modes & inference**: `YIELD`, `PRICE_TO_YIELD`, `CURVE`. If `pricing_mode` is omitted: `clean_price` present -> `PRICE_TO_YIELD`; else `market_yield_pct` present -> `YIELD`; else `--curve` provided -> `CURVE`; else rejected (`MISSING_YIELD`).
- **Curve CSV format & date window**: Columns `tenor_years` (or `date`) and `zero_rate_pct`, with metadata `curve_date`, `compounding` (`CONTINUOUS` or `ANNUAL`), `day_count` (default `ACT/365F`). In `CURVE` mode, `settlement_date` must satisfy `0 <= settlement_date - curve_date <= curve_max_age_days` (`10` in `config/validation.properties`), otherwise rejected with `CURVE_DATE_MISMATCH`.

## 6. Outputs
A `batch` run writes:
- `priced_bonds.csv`: Clean and warned priced rows in input order (CSV-injection guarded for `=`, `+`, `-`, `@`).
- `rejected_records.csv`: Rejected rows with `row_number`, `bond_id`, `field`, `code`, `message`, `suggestion`, `raw_line`.
- `warnings.csv`: Per-row warnings (e.g. `ISIN_CHECKSUM_FAIL`, `NEGATIVE_YIELD`, `HIGH_COUPON`, `VERY_LONG_MATURITY`, `YIELD_FAR_FROM_COUPON`, `DUPLICATE_BOND_ID`, `ELASTICITY_UNDEFINED_AT_ZERO_YIELD`).
- `batch_summary.txt` & `batch_summary.json`: Counts, total dirty currency, error/warning histograms.
- `results_digest.txt`: Timestamp-free SHA-256 over `priced_bonds.csv`, `warnings.csv`, `rejected_records.csv`, and `batch_summary.json`.
- `manifest.json`: Run metadata, input/curve SHA-256, config parameters, and stage timings.

**Rounding policy**: All intermediate arithmetic uses full IEEE-754 `double` precision with `StrictMath`; rounding (`BigDecimal` `HALF_EVEN`, 8 dp for prices/accrued/risk, 6 dp for yield %, 2 dp for currency totals) is applied only at CSV/JSON output.

**File-level errors (exit code `3`, no stack traces)**: `MISSING_REQUIRED_COLUMNS`, `EMPTY_FILE`, `UNREADABLE_OR_INVALID_ENCODING` (strict UTF-8 decoder rejecting malformed/binary bytes), `DUPLICATE_COLUMN_MAPPING`. CLI argument/pricing errors exit `1` or `2`.

## 7. Architecture
```text
core (pure Java 21, zero frameworks)
  |-- convention  (Frequency, 6 DayCounts, BDC, HolidayCalendar registries)
  |-- schedule    (backward ScheduleGenerator, CashFlow, SettlementResolver)
  |-- curve       (YieldCurve, LINEAR_ZERO / LOG_LINEAR_DF Interpolator, CurvePricer)
  |-- pricing     (YieldPricer, PriceResult, CashFlowPv)
  |-- solver      (YtmSolver: safeguarded Newton-Raphson + bisection)
  |-- risk        (RiskCalculator: analytic & effective, ShockSimulator)
  +-- elasticity  (PriceYieldElasticity, DemandElasticity)
  ^-- validation  (ValidationConfig, RowValidator, ISIN Luhn check)
  ^-- batch       (ColumnMapper, BatchRunner, ResultWriter, Digest, Manifest, DataGenerator)
  ^-- audit       (EngineInfo)
  ^-- cli / selfcheck (Main, SelfCheck, GoldenVerifier)
```
- **Pipeline**: `BatchRunner` streams `8192`-row chunks, fuses validation, pricing, and CSV formatting inside parallel worker slices, and collects `Future`s in submission order to preserve input order deterministically without sorting.
- **Boundary rule**: `ArchitectureBoundaryTest` enforces that `core` and `batch` never import `org.springframework`.

## 8. Pricing Formula
For `n` remaining cash flows with `paymentDate > settlementDate` (`f = 1` for `ZERO` by default, `1 + y/f > 0`):
```text
dt_1    = DCF(periodStart_1, payment_1) - DCF(periodStart_1, settle)   (coupon bond, settle > periodStart_1)
        = DCF(settle, payment_1)                                       (otherwise or ZERO)
dt_k    = DCF(payment_{k-1}, payment_k)                                (k = 2..n)
tau_k   = sum_{j=1..k} f * dt_j
Dirty   = sum_{k=1..n} CF_k / (1 + y/f)^tau_k
Accrued = face * couponRate * DCF(periodStart_1, settle)
Clean   = Dirty - Accrued
```
- **First-period rule**: Subtracting `DCF(periodStart_1, settle)` from `DCF(periodStart_1, payment_1)` preserves `accrued + remaining = full period` when `periodStart_1` is adjusted before `settle` under `30/360 US`.
- **Zero-coupon & stubs**: `ZERO` defaults to `f = 1` (`--zero-freq` configurable) and uses `[settle, settle + 1Y]` reference period for `ACT/ACT ICMA`. Stub coupons use notional regular period boundaries `(refStart, refEnd)`.
- **Curve mode & effective risk**: `Dirty = sum CF_k * DF(t_k) / DF(t_settle)` with optional parallel `shift_bp` and per-bond `spread_bps`; `RiskCalculator.computeEffective` uses central-difference `1 bp` curve bumps (`Effective` label).
- **Elasticity**: Because "price elasticity of demand" is ambiguous in a fixed-income context, both **price-yield elasticity** (`-ModDur * y`, tagged `ELASTICITY_UNDEFINED_AT_ZERO_YIELD` at `y = 0`) and **demand elasticity** (arc midpoint and log-log OLS slope) are implemented.

## 9. Supported Conventions & Adding New Ones
- **Frequencies**: `ANNUAL`, `SEMI_ANNUAL`, `QUARTERLY`, `MONTHLY`, `ZERO`.
- **Day counts**: `30/360 US`, `30E/360`, `ACT/360`, `ACT/365F`, `ACT/ACT ISDA`, `ACT/ACT ICMA`.
- **Business day rules**: `UNADJUSTED`, `FOLLOWING`, `MODIFIED_FOLLOWING`, `PRECEDING`.
- **Calendars**: `WEEKENDS`, `TARGET` (`data/calendars/TARGET.csv`, 1990–2060).
- **How to add a convention**:
  - **Day count**: implement `DayCount` in `core/convention/` and register 1 line in `DayCountRegistry.createDefault()`.
  - **Frequency**: add an enum constant in `Frequency.java` and its alias in `Frequency.parse()`.
  - **Calendar**: drop `<NAME>.csv` (one ISO date per line) into `data/calendars/`.

## 10. Verification & Determinism
- **Tests**: **183 / 183 pass** (`mvn test`, including 14 jqwik properties × 1,000 tries = 14,000 checks).
- **QuantLib 1.36 golden parity (320 cases)**:

| Metric | Pass / Total | Max Dev (All 320) | Strict Tol |
|---|---:|---:|---:|
| Accrued | 320 / 320 | `4.938e-13` | `1.0e-8` |
| Clean / Dirty | 318 / 320 | `9.132e-04` | `1.0e-8` |
| YTM (decimal) | 318 / 320 | `5.311e-06` | `1.0e-9` |
| Mod. Duration | 318 / 320 | `1.542e-04` (rel) | `1.0e-5` |
| Convexity | 317 / 320 | `2.551e-04` (rel) | `1.0e-5` |

All **317 / 320** non-exempt cases pass strict tolerances. Three exempted `ZERO | ACT/ACT ICMA` cases (`GLD-0029`, `GLD-0119`, `GLD-0269`) occur because `ql.ZeroCouponBond` lacks `issue_date` and walks 1-year steps backward from maturity instead of `[settle, settle + 1Y]` (`scripts/prove_zero_icma.py`).
- **Determinism (Digest D4)**: `893b4edfe5ad75c6ac0278c6f94af42c794d5b131c161e97b6d5c5fc6ff55f27` (50k: `47,038` clean, `1,980` warned, `982` rejected), bit-identical across `1T`, `8T`, `chunk 2048`, container `/tmp`, and Windows bind mount.

## 11. Performance
Measured on 4-core/8-thread Intel i5-1155G7 inside Docker Linux (`openjdk 21.0.6`):
- **Warm latencies (`bench all`)**: schedule `p50=1.291 / p99=5.562 µs`; price `p50=2.277 / p99=5.642 µs`; YTM `p50=10.889 / p99=28.694 µs`.
- **50k `/tmp` throughput**: warm `8,569 rows/s` (1T, `5,835.0 ms`) to `40,782 rows/s` (8T, `1,226.0 ms`, `4.76x`); cold single-JVM `batch`: `8,335 rows/s` (1T, `5,998.6 ms`), `14,209 rows/s` (8T `/tmp`, `3,519.0 ms`), `11,231 rows/s` (8T Windows bind mount, `4,452.1 ms` — bind-mount writes are ~30% slower).
- **100k vs 1M (8T `/tmp`)**: `2,537.5 ms` (`39,408/s`, `1,170.5 MB` heap) vs `23,203.2 ms` (`43,098/s`, `1,553.8 MB` heap).
- **10x bottleneck**: `price` accounts for `72.5%` (`16,824.3 ms` at 1M) due to per-row schedule generation and 4 shock reprices; `parse` is `13.9%` (`3,213.9 ms`, `HashMap` per row).
- **Build time**: `46.50 s` cold `docker build --no-cache`; `10.46 s` warm `selfcheck`; fresh-clone `57.21 s`.

## 12. Optional UI
An optional Spring-free HTTP API and single-page UI (`serve --port 8080`, using `com.sun.net.httpserver`) exists only on the `ui` branch and is **not** part of the frozen `main` / `final-submission` commit. To run it from branch `ui`:
```powershell
docker run --rm -p 8080:8080 bondforge:1.0.0 serve --port 8080
```

## 13. Known Limitations & Repository Layout
- **Limitations**: Fixed-rate bullet and zero-coupon bonds only (callable, floating-rate, amortising, and ex-coupon bonds are excluded); no Spring Boot REST API or database on `main`.
- **Layout**:
```text
├── Dockerfile
├── Makefile
├── pom.xml
├── README.md
├── SUBMISSION.md
├── DEFENSE.md
├── project.md
├── config/
│   ├── column_aliases.properties
│   └── validation.properties
├── data/
│   ├── calendars/TARGET.csv
│   ├── golden/golden_prices.csv
│   └── sample/ (bonds_sample.csv, curve_sample.csv, demand_observations.csv)
├── scripts/ (Dockerfile.golden, gen_golden.py, prove_zero_icma.py, requirements.txt)
├── src/main/java/com/bondforge/ (core, validation, batch, audit, selfcheck, cli)
└── tests/java/com/bondforge/
```
