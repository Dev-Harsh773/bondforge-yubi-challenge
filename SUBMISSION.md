# BondForge — Submission Summary

## 1. Approach and Architecture
BondForge is a deterministic, cash-flow-centric fixed-income pricing engine in pure Java 21. A dependency-free `core` package implements conventions, backward schedule generation, yield-curve interpolation, yield/curve pricing, safeguarded YTM solving, analytic risk, and elasticity. `validation`, `batch`, `audit`, `selfcheck`, and `cli` wrap `core` in a streaming, chunked parallel pipeline packaged as `bondforge.jar`.

## 2. Key Design Decisions and Trade-offs
- **Cash-flow-centric engine**: Schedules are generated once per bond as immutable `CashFlow` records shared identically by yield pricing, curve pricing, YTM solving, and risk.
- **`double` hot path + `BigDecimal` oracle**: Production uses IEEE-754 `double` with `StrictMath`, verified against a 34-digit `BigDecimal` reference (`108.4x` faster, max diff `1.705e-12` over 250 bonds).
- **Own safeguarded solver**: Newton-Raphson (analytic `dP/dy`) with bisection fallback on `1 + y/f > 0`, returning explicit status (`OK`, `NO_BRACKET`, `NO_CONVERGENCE`, `INVALID_PRICE`).
- **`StrictMath` cost**: Isolated 8T 50k kernel overhead is `+616.05%` (`165.06 ms` vs `23.05 ms` for `Math`), adding ~`142 ms` (~4.6%) to a ~`3.2 s` end-to-end 50k batch—worthwhile for cross-platform bit-reproducibility.
- **Fused parallel pipeline**: Validation, pricing, and CSV formatting run inside `8192`-row chunk slices collected in future order, preserving input order without sorting.

## 3. Correctness Evidence
- **183 / 183 tests pass** (`mvn test`): unit, CLI, validation (including curve-date window boundaries), 31 adversarial tests (corrupted/binary UTF-8, truncated CSV, BOM, duplicate headers, CSV-injection unicode IDs, mixed EOL), and 14 jqwik properties × 1,000 tries (14,000 checks).
- **QuantLib 1.36 golden parity (320 cases)**:

| Metric | Pass / Total | Max Dev (All 320) | Strict Tol |
|---|---:|---:|---:|
| Accrued | 320 / 320 | `4.938e-13` | `1.0e-8` |
| Clean / Dirty | 318 / 320 | `9.132e-04` | `1.0e-8` |
| YTM (dec) | 318 / 320 | `5.311e-06` | `1.0e-9` |
| Mod. Duration | 318 / 320 | `1.542e-04` (rel) | `1.0e-5` |
| Convexity | 317 / 320 | `2.551e-04` (rel) | `1.0e-5` |

All **317/320** non-exempt cases pass every strict tolerance. Three exempted `ZERO | ACT/ACT ICMA` cases (`GLD-0029`, `GLD-0119`, `GLD-0269`) are proven Category-3 QuantLib differences: `ql.ZeroCouponBond` lacks `issue_date`, so QuantLib `ActualActual(ISMA)` walks 1-year steps backward from maturity instead of `[settle, settle+1Y]` (`scripts/prove_zero_icma.py` reproduces the exact `9.132e-04` diff).

## 4. Determinism Proof
Baseline digest **D4** (`893b4edfe5ad75c6ac0278c6f94af42c794d5b131c161e97b6d5c5fc6ff55f27`, 50,000 rows: `47,038` clean, `1,980` warned, `982` rejected) is identical across 1T, 8T, chunk `2048`, container `/tmp`, and Windows bind mount. Timestamps and run durations exist only in `manifest.json`, excluded from `results_digest.txt`.

## 5. Performance (4c/8t i5-1155G7, Docker)
- **Latencies (warm `bench all`)**: schedule `p50=1.291 / p99=5.562 µs`; price `p50=2.277 / p99=5.642 µs`; YTM `p50=10.889 / p99=28.694 µs`.
- **50k `/tmp` scaling**: warm `bench all` `8,569 rows/s` (1T, `5,835 ms`) -> `40,782 rows/s` (8T, `1,226 ms`, **4.76x**). Cold single-JVM `batch`: `8,335 rows/s` (1T) -> `14,209 rows/s` (8T `/tmp`) vs `11,231 rows/s` (8T Windows bind mount; bind-mount writes are ~30% slower).
- **100k vs 1M (8T `/tmp`)**: 100k `2,538 ms` (`39,408/s`, `1,171 MB` heap) -> 1M `23,203 ms` (`43,098/s`, `1,554 MB` heap).
- **10x bottleneck**: `price` is `72.5%` (`16.8 s` at 1M) from per-row schedule generation and 4 shock reprices; `parse` is `13.8%` (`HashMap` per row). Remediate via array-backed rows, reusable shock buffers, and schedule caching.
- **Build time**: Lean `Dockerfile` builds in `46.50 s` cold (`docker build --no-cache`); `selfcheck` runs in `10.46 s` warm.

## 6. Interpretation Choices
- Implemented both price-yield elasticity and demand elasticity (arc midpoint + log-log).
- Zero-coupon compounding defaults to `f=1` (configurable `--zero-freq`).
- `CURVE_DATE_MISMATCH` allows `0 <= settlement - curve_date <= curve_max_age_days` (default 10, `config/validation.properties`).
- Invalid ISIN emits `ISIN_CHECKSUM_FAIL` warning (never rejects).
- Rounding applies only at output serialization.

## 7. AI Audit Log
Antigravity AI assisted with boilerplate, test scaffolding, and refactoring. Real AI mistakes caught and fixed:
1. **Street-convention pricing (`AI-010`, biggest bug)**: Section 2 `tau_k = w + k - 1` passed all self-written tests (`BigDecimal` parity `1.7e-12`), yet differed from QuantLib by up to `7.945` per 100 on `191/320` stubbed/adjusted cases because tests shared the same assumptions. Caught by QuantLib 1.36; fixed via sequential day-count compounding (`D-041`) and QuantLib first-period `DC(start, pay) - DC(start, settle)`.
2. **Unadjusted `issueDate` (`AI-006`)**: `ScheduleGenerator` kept `accrualDates[0]` unadjusted when `adjustedAccrual=true`, causing a `1.34e-2` accrued error on `GLD-0022`. Fixed to `320/320` accrued parity (`4.938e-13`).
3. **`30/360 US` & `TARGET` golden bugs (`AI-007`)**: Mapped `30/360 US` to `Thirty360.NASD` before correcting to `Thirty360.USA`, and extended `TARGET.csv` to 1990–2060.

## 8. Limitations and Cut Items
No Spring Boot REST API or DB (cut per `D-035` to keep cold Docker build under 180 s). An optional Spring-free HTTP API/UI (`serve`, `com.sun.net.httpserver`) lives on the `ui` branch. Callable, floating, amortising, and ex-coupon bonds are out of scope.

## 9. Next Steps
Add array-backed row parsing, a thread-safe schedule cache, and an optional Spring Boot profile (`-Papi`) outside the default image.
