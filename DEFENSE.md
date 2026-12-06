# BondForge — Live Defense Study Sheet

## 1. Likely Live Questions & Crisp Answers

1. **Why Newton-Raphson + bisection instead of pure Newton or pure bisection?**
   - On `1 + y/f > 0`, dirty price `P(y)` is strictly decreasing and convex (`dP/dy < 0`). Pure Newton converges quadratically (~5–6 iterations) when near the root, but can overshoot `y <= -f` on extreme prices. Bracketing `[lo, hi]` first guarantees a root exists, and falling back to bisection whenever a Newton step leaves `(lo, hi)` guarantees convergence within `100` iterations without ever returning a silent wrong yield (`NO_BRACKET` / `NO_CONVERGENCE` / `INVALID_PRICE`).

2. **Why `StrictMath` instead of `Math`, and what does it cost?**
   - `Math.pow` can use platform-specific CPU/SIMD intrinsics (`x86` vs `ARM`), risking 1-ULP drift across machines. `StrictMath.pow` is bit-identical everywhere. In our isolated 8-thread 50k kernel, `StrictMath` is `165.06 ms` vs `23.05 ms` for `Math` (`+616%` kernel overhead, `~142 ms` absolute), which is only `~4.6%` of the `~3.2 s` end-to-end 50k batch.

3. **Why `double` hot path + `BigDecimal` reference instead of `BigDecimal` everywhere?**
   - `BigDecimal` has no fractional `pow` in the JDK; our 34-digit `ln`/`exp` implementation is `108.4x` slower (`559.52 ms` vs `5.16 ms` over 250 bonds). Using `double` in production and `BigDecimal` in tests gives `1.705e-12` max error at ~2.3 µs/bond.

4. **How is determinism guaranteed, and how would you break it?**
   - Guaranteed by: `StrictMath`, `Locale.ROOT`, `TreeMap`/fixed iteration order, `LinkedHashMap`/future-order chunk collection, timestamp-free CSV/JSON result files, and `D4 = 893b4edfe5ad75c6...` verified across `1T == 8T == chunk 2048 == /tmp == bind mount`.
   - Ways to break it: accumulating `totalDirtyCurrency` in parallel without fixed-order reduction, writing `Instant.now()` into `priced_bonds.csv`, or using `HashMap.keySet()` iteration order in output serialization.

5. **How is input row order preserved under 8-thread parallelism?**
   - `BatchRunner` reads `8192`-row chunks, splits each chunk into contiguous worker slices, submits them via `pool.invokeAll(tasks)`, and iterates `futures` in submission order (`f.get()`), writing rows sequentially to `ResultWriter`. No sorting needed.

6. **Day counts with worked numeric examples (`2020-02-29` to `2021-02-26`, and `2024-01-15` to `2024-07-15`):**
   - `30/360 US`: `2020-02-29` (last day of Feb) -> `d1 = 30`; `2021-02-26` (not last day of Feb) -> `d2 = 26`. Days = `360*(1) + 30*(0) + (26 - 30) = 356` -> `356/360`.
   - `30E/360`: `d1 = min(29, 30) = 29`, `d2 = 26` -> `360 + (26 - 29) = 357` -> `357/360`.
   - `ACT/ACT ISDA`: splits across calendar years by `365` (non-leap) and `366` (leap). E.g. `2023-12-01` to `2024-02-01` = `30/365 + 32/366`.
   - `ACT/ACT ICMA`: `actual_days / (f * ref_period_days)`. For semi-annual (`f=2`) `2024-01-15` to `2024-07-15` (`182` days in leap year): `182 / (2 * 182) = 0.50000000`.

7. **EOM and stub handling:**
   - Schedule generation steps backward from `maturityDate`. When `eom=true` and `maturityDate` is month-end, every stepped coupon date—and `firstCouponDate` (`D-043`)—snaps to month-end. For a short/long first stub, `refStart` is the notional previous regular date (`stepBackward(firstCoupon, stepMonths)`), so ICMA uses a true regular reference period.

8. **Business day rules:**
   - `UNADJUSTED` (keep date), `FOLLOWING` (next business day), `PRECEDING` (previous business day), `MODIFIED_FOLLOWING` (next business day unless it crosses into next month, then previous).

9. **Accrued / Clean / Dirty relationship:**
   - `Dirty = Clean + Accrued`. Accrued = `face * couponRate * DCF(periodStart_1, settle, refStart_1, refEnd_1)` (`0` on coupon dates and for `ZERO`). On coupon dates, `Dirty = Clean`.

10. **Duration / Convexity / DV01 on a 5y 5% semi-annual par bond (`y = 5%`, `Clean = 100`):**
    - Macaulay duration `≈ 4.4854` yrs, **Modified duration `= 4.3760` yrs**, **Convexity `≈ 21.84`**, **DV01 `= 0.04376` per 100** (`0.01%` yield move), **Price-yield elasticity `= -ModDur * y = -4.3760 * 0.05 = -0.2188`**.

11. **Why is 1T vs 8T speedup 4.76x (`bench all`) and not 8x?**
    - Hardware has 4 physical cores / 8 hyperthreads (SMT shares execution units, ~1.2–1.3x per pair), plus serial `parse` (`readChunk`) and `write` (`ResultWriter` + SHA-256) stages (Amdahl's Law).

12. **What is the 10x bottleneck?**
    - `price` is `72.5%` of 1M runtime (`16.8 s` of `23.2 s`) due to per-row schedule generation + 4 shock reprices; `parse` is `13.8%` (`HashMap` per row). Peak heap grew `1,171 MB -> 1,554 MB` (`100k -> 1M`).

13. **What were the QuantLib mismatches and what did they teach?**
    - `AI-010`: Street `w + k - 1` diverged by up to `7.945` on 191/320 cases (caught only by QuantLib, not self-written `BigDecimal` tests). `AI-006`: `accrualDates[0]` unadjusted. `AI-008`: `firstCouponDate` not snapped to EOM. `0.1`: `DC(start, pay) - DC(start, settle)` vs `DC(settle, pay)` on `2020-02-29` `30/360 US`. Lesson: always test against an independent oracle.

14. **Why were Spring Boot and DB cut?**
    - Cut List #1 (`D-035`): Spring Boot added dependency/build weight threatening the 180 s cold-build budget, while scoring focuses on engine correctness, tests, performance, and defense.

15. **Why does the optional API use `com.sun.net.httpserver` instead of Spring Boot?**
    - Zero new Maven dependencies, zero cold-build bloat (`+0` external JARs), and `ArchitectureBoundaryTest` still guarantees `core` and `batch` stay pure Java.

16. **How does the API prevent path traversal, XSS, and CSV injection?**
    - Curve files are restricted to `data/sample/` with `/` / `\` / `..` rejected; batch downloads require a live UUID `run_id` and an allowlisted filename (`priced_bonds.csv`, `rejected_records.csv`, `warnings.csv`). The static UI uses `textContent` everywhere (never `innerHTML`), and `ResultWriter.guardCsv` prefixes `=`, `+`, `-`, `@` cells with `'`.

17. **How are oversized uploads and temp files handled in `POST /api/batch`?**
    - `readBodyBounded` enforces a `20 MB` cap (`HTTP 413 PAYLOAD_TOO_LARGE`). Each run writes to a unique temp directory reaped after 30 minutes or on server shutdown.

18. **How do you know `/api/price` and `/api/batch` give the exact same numbers as the CLI?**
    - `BondForgeServer` calls the exact same `ScheduleGenerator`, `YieldPricer`, `YtmSolver`, `CurvePricer`, `RiskCalculator`, `ShockSimulator`, and `BatchRunner` methods; `ApiServerTest` asserts parity with CLI values and identical `results_digest` on `bonds_sample.csv`.

---

## 2. Modified Constraint Drills

1. **Add a new day count (e.g., `ACT/365 NL` or `30E/360 ISDA`)**:
   - Create `Act365NlDayCount.java` implementing `DayCount` in `core/convention/`.
   - Register 1 line in `DayCountRegistry.createDefault()`.
   - Verify: `mvn -Dtest=DayCountTest test`.
2. **Add a new frequency (e.g., `BI_MONTHLY`, 6/year, 2 months)**:
   - Add `BI_MONTHLY(6, 2)` to `Frequency.java` + aliases in `Frequency.parse()`.
   - Verify: `mvn -Dtest="ScheduleGeneratorTest,ScheduleProperties" test`.
3. **Change output rounding from 8 dp to 6 dp**:
   - Edit `PRICE_SCALE` / `formatDecimal(..., 8)` in `batch/ResultWriter.java`.
   - Note: `results_digest.txt` will change; update expected digests in `BatchPipelineTest` if asserted, then `mvn test`.
4. **Switch zero-coupon yield compounding from `f=1` to `f=2` (semi-annual)**:
   - Pass `--zero-freq 2` on CLI, or change `YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ = 2`.
   - Verify: `mvn -Dtest="YieldPricerTest,YtmSolverTest" test`.
5. **Add amortising principal**:
   - Extend `ScheduleSpec` with an optional `double[] principalSchedule` (or factor list), update `ScheduleGenerator.generate()` so `principal` per period uses the amortised amount instead of `i == n ? faceValue : 0.0`, and adjust notional remaining for coupon accrual.
   - Verify: sum of `principal` equals `faceValue`, and `YieldPricer` / `RiskCalculator` work unchanged because they are cash-flow-centric.
6. **Handle a missing curve tenor (exact tenor not in curve CSV)**:
   - Already handled by `Interpolator` (`LINEAR_ZERO` / `LOG_LINEAR_DF` with flat extrapolation outside `[t_min, t_max]`). To reject extrapolation instead, add a bounds check in `Interpolator.java` throwing `PricingException("TENOR_OUT_OF_RANGE", ...)`.
7. **Change chunk size or thread count**:
   - CLI flags `--chunk-size 2048 --threads 4`, or change `BatchConfig.DEFAULT_CHUNK_SIZE`. Digest remains identical (`D4`).
8. **Add a new error code with threshold from config**:
   - Add key in `config/validation.properties`, getter in `ValidationConfig.java`, and check in `RowValidator.java` adding `ValidationIssue(..., "NEW_CODE", ...)`.
   - Verify: `mvn -Dtest=ValidationTest test`.
9. **Add a callable-bond yield-to-worst sketch**:
   - Given a list of `(callDate, callPrice)` pairs, truncate the schedule at each `callDate` (replacing remaining principal with `callPrice`), solve `YtmSolver.solve(...)` to each call date plus maturity, and take `min(yield)`.

---

## 3. Numbers to Know by Heart

| Metric | Value |
|---|---|
| Total tests | **183 / 183** passing (incl. 14 jqwik properties × 1,000 = 14,000 checks) |
| QuantLib 1.36 golden | **320/320** accrued (`4.938e-13`); **317/320** strict (`1e-8` price, `1e-9` YTM, `1e-5` risk); **3** `ZERO ACT/ACT ICMA` exemptions (`max 9.132e-4`) |
| Final baseline digest `D4` | `893b4edfe5ad75c6ac0278c6f94af42c794d5b131c161e97b6d5c5fc6ff55f27` (`1T == 8T == 2048 == bind`) |
| 50k stress counts | `47,038` clean / `1,980` warned / `982` rejected |
| Warm 50k throughput (`bench all`) | 1T: **8,569 rows/s** (`5,835 ms`) \| 8T: **40,782 rows/s** (`1,226 ms`, **4.76x** speedup) |
| Cold 50k `batch` (`1T / 8T / bind`) | `8,335/s` (`5,999 ms`) / `14,209/s` (`3,519 ms`) / `11,231/s` (`4,452 ms`) |
| 100k / 1M (`T=8` warm) | `39,408/s` (`2.54 s`, `1,171 MB`) / `43,098/s` (`23.20 s`, `1,554 MB`) |
| Latencies p50 / p99 (warm) | schedule `1.29 / 5.56 µs` \| price `2.28 / 5.64 µs` \| ytm `10.89 / 28.69 µs` |
| Lean cold Docker build / `selfcheck` | **46.50 s** cold (`docker build --no-cache`) / **10.46 s** warm (`selfcheck`) |

---

## 4. Real Bugs in 3 Sentences Each
- **`AI-010` (Street-convention `w + k - 1`)**: Our Section 2 pricer used `tau_k = w + k - 1`, which passed all self-written tests and `BigDecimal` parity (`1.7e-12`) because the tests shared the same formula. Independent QuantLib 1.36 verification caught discrepancies up to `7.945` per 100 on 191/320 stubbed/adjusted bonds. We unified production on sequential day-count compounding (`D-041`) and QuantLib's first-period `DC(start, pay) - DC(start, settle)`.
- **`AI-006` (Unadjusted `issueDate` accrual)**: `ScheduleGenerator` kept `accrualDates[0]` unadjusted even when `adjustedAccrual=true`, causing a `1.34e-2` accrued error on weekend-issued `GLD-0022`. Adjusting `accrualDates[0]` (guarded for 1-day bonds) brought accrued parity to `320/320` (`4.938e-13`).
- **`AI-008` (EOM `firstCouponDate` snapping)**: When `eom=true` and `maturityDate` is month-end, `ScheduleGenerator` failed to snap a mid-month `firstCouponDate` (`2020-09-05` -> `2020-09-30`), causing a `1.30e-2` clean-price error on `GLD-0135`. Snapping `firstCouponDate` to month-end under `applyEom` fixed it to `< 1e-10`.
