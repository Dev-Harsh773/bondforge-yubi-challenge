# Problem 1 – High-Precision Bond Pricing Engine

Candidate Name: Harsh Shringi
Institution & Roll Identifier: VIT Bhopal University | 23BCE11192
GitHub Repository Link: https://github.com/Dev-Harsh773/bondforge-yubi-challenge
Target Commit Hash: ae24c419451c92ab57fe1f4bab4c095998fe8df1 (code frozen at this commit; later commits are documentation only)

## 1. Problem Definition

Build a deterministic Java 21 bond pricing engine for bullet and zero-coupon bonds. Given terms, settlement, and yield, clean price, or zero-rate curve, it generates schedules across six day-count and four business-day conventions, prices bonds, solves YTM, computes risk/elasticity, validates CSVs in parallel, and matches QuantLib 1.36.

## 2. Solution Approach with Use Case

Docker flow (`make run` or `docker run`):

1. `selfcheck`: prices `bonds_sample.csv`, runs 50,000 seeded stress rows (8T/1T, identical digests), verifies 320 QuantLib cases (`SELFCHECK PASS`).
2. `batch`: ingests CSVs via `config/column_aliases.properties`, writing `priced_bonds.csv`, `warnings.csv`, `rejected_records.csv`, `results_digest.txt`, `manifest.json`.
3. `price`, `schedule`, `elasticity`, `verify`: single-bond pricing, schedules, demand elasticity, golden verification.

Trade-offs:

- `double` + `StrictMath` vs `BigDecimal`: JDK `BigDecimal` lacks fractional `pow`; our 34-digit oracle is 108.4x slower (`559.52 ms` vs `5.16 ms`, max `1.705e-12`). `StrictMath` gives cross-platform determinism (~4.6% batch cost).
- Safeguarded Newton-Raphson + bisection YTM solver (`1+y/f>0`, `OK | NO_BRACKET | NO_CONVERGENCE | INVALID_PRICE`).
- Spring Boot, DB, React cut (`D-035`): any stack is permitted and scoring targets engine correctness, tests, performance, and defense (cold build `46.50 s`).

## 3. User Interface Design

The primary interface is the dependency-free CLI (`selfcheck`, `batch`, `price`, `schedule`, `elasticity`, `verify`, `gen-data`, `bench`). An optional `com.sun.net.httpserver` API/SPA (`serve`) exists only on branch `ui`, outside the frozen commit.

## 4. System Architecture & Technical Approach

Layers: pure Java `core` (`convention`, `schedule`, `curve`, `pricing`, `solver`, `risk`, `elasticity`), `validation`, `batch`, `cli`/`selfcheck`/`audit` (zero Spring).

Pricing formula (sequential day-count compounding, `paymentDate > settlementDate`, `1+y/f>0`, `f=1` for `ZERO`):

- First period: `dt_1 = DCF(periodStart_1,pay_1) - DCF(periodStart_1,settle)` when coupon bond and `settle > periodStart_1` (`accrued + remaining = full period`), else `DCF(settle,pay_1)`.
- Subsequent: `dt_k = DCF(pay_{k-1},pay_k)`, `tau_k = sum_{j=1..k} f*dt_j`, `Dirty = sum CF_k/(1+y/f)^tau_k`, `Clean = Dirty - Accrued`.
- Curve mode: `LINEAR_ZERO` / `LOG_LINEAR_DF`, flat extrapolation, `Dirty = sum CF_k*DF(t_k)/DF(t_settle)`, `1 bp` central-difference effective risk.
- Risk/elasticity: analytic Macaulay/Modified duration, convexity, DV01; price-yield elasticity (`-ModDur*y`, warning at `y=0`) and demand arc/log-log elasticity.

Pipeline: `BatchRunner` streams `8192`-row chunks, fuses validation, pricing, and CSV formatting in worker slices, and collects `Future`s in input order.

## 5. Invariants, Concurrency & Edge Conditions

- Invariants: `Clean + Accrued = Dirty`; YTM round-trip `<= 1e-12*max(1,Dirty)`; input-order output; timestamp-free `results_digest.txt` (`manifest.json` holds timestamps).
- **183/183 tests pass** (`mvn test`, including 14 jqwik properties × 1,000 tries = 14,000 checks), covering UTF-8 errors (`UNREADABLE_OR_INVALID_ENCODING`, exit 3), truncated CSVs, BOM, `curve_max_age_days=10`.
- **QuantLib 1.36 (320 cases)**: Accrued `320/320` (`4.938e-13`, tol `1e-8`); Clean/Dirty `318/320` (`9.132e-04`, tol `1e-8`); YTM `318/320` (`5.311e-06`, tol `1e-9`); ModDur `318/320` (`1.542e-04`, tol `1e-5`); Convexity `317/320` (`2.551e-04`, tol `1e-5`). All **317/320** non-exempt pass strict tolerances; 3 exempted `ZERO | ACT/ACT ICMA` cases (`GLD-0029`, `GLD-0119`, `GLD-0269`) occur because `ql.ZeroCouponBond` lacks `issue_date` and steps backward from maturity instead of `[settle,settle+1Y]` (`scripts/prove_zero_icma.py`).
- **Digest D4**: `893b4edfe5ad75c6ac0278c6f94af42c794d5b131c161e97b6d5c5fc6ff55f27` (50k: `47,038` clean, `1,980` warned, `982` rejected), identical across `1T`, `8T`, `chunk 2048`, `/tmp`, Windows bind mount.

## 6. Empirical Benchmarks & Performance Metrics

Hardware: 4c/8t i5-1155G7, Docker Linux (`openjdk 21.0.6`).

- Warm latencies (`bench all`): schedule `p50=1.291/p99=5.562 µs`; price `2.277/5.642 µs`; YTM `10.889/28.694 µs`.
- 50k `/tmp`: warm `8,569/s` (1T, `5,835 ms`) to `40,782/s` (8T, `1,226 ms`, 4.76x); cold `batch` `8,335/s` (1T), `14,209/s` (8T `/tmp`), `11,231/s` (8T bind mount, ~30% slower writes).
- 100k vs 1M (8T `/tmp`): `2,537.5 ms` (`39,408/s`, `1,170.5 MB` heap) vs `23,203.2 ms` (`43,098/s`, `1,553.8 MB` heap).
- Build: `46.50 s` cold; `10.46 s` warm `selfcheck`; fresh-clone `57.21 s`.

## 7. Trade-Off Analysis & Scalability Limits

Speedup is 4.76x (not 8x) from 4 physical cores (SMT) and serial parse/write stages. At 1M rows, `price` (`16,824.3 ms`, `72.5%`) dominates via per-row schedules and 4 shock reprices; `parse` is `13.9%` (`3,213.9 ms`, `HashMap` per row). Remediate via array-backed rows, reusable shock buffers, schedule caching. Excludes callable, floating, amortising, ex-coupon bonds.

## 8. AI Assistance Audit Log

Antigravity AI assisted with boilerplate, tests, and refactoring. Real mistakes caught and fixed:

1. **`AI-010` (main bug – street-convention pricing)**: Section 2 `tau_k = w + k - 1` passed all self-written tests (`BigDecimal` parity `1.705e-12`) yet differed from QuantLib by up to `7.945` per 100 on `191/320` stubbed/adjusted cases because tests shared the same assumptions. Caught by QuantLib 1.36; fixed via sequential day-count compounding (`D-041`) and first-period `DC(start, pay) - DC(start, settle)`.
2. **`AI-006` (unadjusted `issueDate`)**: `ScheduleGenerator` skipped adjusting `accrualDates[0]` (`1.34e-2` accrued error on `GLD-0022`). Fixed to `320/320` accrued parity (`4.938e-13`).
3. **`AI-007` (`30/360 US` & `TARGET`)**: Mapped `30/360 US` to `Thirty360.NASD` before correcting to `Thirty360.USA`, and extended `TARGET.csv` to 1990–2060.

Human verified: QuantLib golden oracle, fresh-clone Docker build, `D4` parity, and `183/183` test runs.
