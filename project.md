# BondForge: Problem 1, High-Precision Bond Pricing Engine

**Yubi Engineering Campus Challenge. Master project file for the build agent.**

This file has two parts:

- **PART A: the specification and working rules.** Read-only for you (the agent). Change it only if the user approves.
- **PART B: the Living Log.** Append-only. Every decision, failure, test result, benchmark number, AI mistake and open question goes here. This is the single source of context for the whole project. Re-read Part B at the start of every section.

---

# PART A: SPECIFICATION AND RULES

## A0. Read this first: how you must work

The user has about **2 hours** in total. The work is split into **5 big sections**. You build ONE section at a time and then **STOP**.

**Gate protocol (strict):**

1. Work only on the current section. Do not start the next one, even if you finish early.
2. When the section's Definition of Done is met, do these in order:
   1. Run the section's tests and numbers (see its "Record these numbers" list).
   2. Append everything to Part B (decisions, failures, numbers, AI mistakes).
   3. `git add -A && git commit -m "section-N: <summary>"` and `git tag section-N`.
   4. Print the **Section Report** (template in A8).
   5. **STOP and wait.** Do not continue until the user writes exactly: `APPROVED SECTION N`.
3. If the user writes `CHANGES REQUESTED: ...`, fix it, re-test, update Part B, re-commit, re-report, and wait again.
4. The user's per-section prompt takes precedence over this file for that section, but you must log any deviation as a decision in Part B.
5. Do not ask questions mid-section unless you are truly blocked. For any ambiguity, pick the default in this file, log it as a decision with a one-line rationale, and list it under "Questions" in the report.
6. Never push to a remote. The user handles git remotes and the final freeze.

**Integrity rules (the user will be questioned live on all of this):**

- **Never invent numbers.** Every test count, latency, throughput or error figure in Part B must come from a command you actually ran. Record the command beside the number.
- Never claim "tests pass" without running them. If something is not done or not working, say so plainly.
- Log failures honestly, including your own wrong assumptions and bugs. The brief requires a real AI-mistake audit. Do not fabricate one and do not hide one.
- No hard-coded answers, lookup tables for results, or bond-specific special cases. The engine must be rule-driven and must generalise to unseen data (the brief disqualifies over-fitted solutions).
- Leave no TODO stubs or dead code at the end of a section. If something is out of scope, document it in Part B instead.
- Keep terminal output short. Run Maven with `-q` where practical.

**Time boxes (total about 110 minutes, 10 minutes buffer):**

| Section | Content | Box |
|---|---|---|
| 1 | Foundation, Docker/Make pipeline, conventions, schedules | 25 min |
| 2 | Pricing, YTM, risk, curve, elasticity, shocks | 25 min |
| 3 | Validation, batch pipeline, data generator, `make run`, thin API/UI | 25 min |
| 4 | Golden verification, adversarial tests, benchmarks | 20 min |
| 5 | Hardening, README, SUBMISSION.md, defense sheet | 15 min |

If a section runs over its box by 50%, stop, report, and apply the **Cut List** (A4) instead of pushing on.

---

## A1. Mission and how it is scored

Build a **deterministic, high-throughput bond pricing engine** that handles market data, term-sheet conventions, day-count fractions, cash-flow schedules and price elasticity.

Scoring weights from the organiser's brief. Prioritise accordingly:

| Pillar | Weight | What it means for you |
|---|---|---|
| Correctness and system invariants | 35% | Golden verification, property tests, edge cases, determinism proof |
| Engineering rigor and maintainability | 25% | Clean modules, docs, reproducible build, tests |
| Performance and quantitative depth | 20% | Measured latency percentiles, throughput, scaling, honest baselines |
| Technical defense | 20% | The user must explain and change the code live, so keep it simple, readable and extensible |

## A2. Non-negotiable mandates from the brief

1. **One-command run:** `make run` (and a plain `docker build` + `docker run` equivalent) builds and runs everything end-to-end on sample data in **under 3 minutes** on a clean machine. Target is 150 s or less cold, to leave margin. It must **exit** by itself (no server left running).
2. **Strict dependency pinning:** exact versions for every dependency, plugin, Docker base image tag and Maven version. No ranges, no `LATEST`/`RELEASE`, no unpinned `pip` packages. Unpinned or failing container init means instant failure.
3. **Empirical invariants:** automated tests that demonstrate core invariants (listed in A5.9).
4. **Generalisation:** the evaluator will run out-of-sample data, stress loads and **modified constraints live**. Conventions must be pluggable (see A6.3).
5. **Freeze:** the user submits one exact commit SHA. No commits after the deadline.
6. **Required repo layout** (root is the current working folder):

```text
./
├── README.md        # architecture/execution flow + run commands
├── SUBMISSION.md    # write-up, 800 words max (template in A9)
├── Dockerfile       # production container, pinned
├── Makefile
├── pom.xml
├── src/             # modular main code
├── tests/           # unit, edge-case and invariant tests (+ tests/resources)
├── data/            # sample data, calendars, golden files
├── config/          # column aliases, validation thresholds, defaults
└── scripts/         # offline helper scripts (QuantLib golden generator, env info)
```

## A3. Technology decisions (already made)

| Area | Choice | Note |
|---|---|---|
| Language | Java 21 (Temurin) | Core is **pure Java**, with no Spring imports in `core`/`batch` packages |
| Build | Maven, single module, pinned wrapper or pinned image | `testSourceDirectory = tests/java`, `testResources = tests/resources` |
| Thin API/UI | Spring Boot (starter-web only) + one static HTML page | Optional, first on the Cut List. Never started by `make run` |
| CSV | Apache Commons CSV (pinned) | Streaming |
| Tests | JUnit 5, jqwik (property tests) | Pinned |
| Reference verification | QuantLib (Python package) used **offline** to generate golden CSV, committed to `data/golden/` | Docker run needs no Python |
| High-precision reference | `BigDecimal` reference pricer (test scope). A pinned big-math library is allowed for fractional powers | Used for parity tests |
| Benchmarks | Custom harness with warm-up, fixed seed and percentiles | JMH is a stretch goal only |
| Database, Redis, auth, React, PDF, file manager | **NOT used** | See D-002 |

Pin everything. Verify that each chosen version exists by actually building. Record the exact versions in Part B.

## A4. Scope: in, out, cut list

**In scope (must deliver):**

- Fixed-rate bullet bonds and zero-coupon bonds.
- Frequencies: ANNUAL, SEMI_ANNUAL, QUARTERLY, MONTHLY, ZERO (at maturity).
- Day counts (minimum 6): `30/360 US`, `30E/360`, `ACT/360`, `ACT/365F`, `ACT/ACT ISDA`, `ACT/ACT ICMA`. (`30/360 Bond Basis` is a bonus.)
- Business-day conventions: UNADJUSTED, FOLLOWING, MODIFIED_FOLLOWING, PRECEDING.
- Calendars: `WEEKENDS` plus data-driven holiday calendars loaded from CSV.
- End-of-month rule, stub periods (via optional first coupon date; short/long first period), settlement lag (T+N business days) or explicit settlement date.
- Pricing from yield, YTM from clean price, and pricing from a **yield curve** (market data) with interpolation and parallel shift.
- Accrued, clean and dirty price. Cash-flow table with PVs.
- Macaulay duration, modified duration, convexity, DV01, price-yield elasticity.
- Price elasticity of demand module (A5.7).
- Yield shock simulator (full reprice vs duration vs duration+convexity).
- Validation (errors vs warnings, per-field messages), row-level batch resilience, deterministic parallel batch, audit manifest.
- Seeded data generator for stress tests.
- Golden verification vs QuantLib, BigDecimal parity, property and adversarial tests, benchmarks.

**Explicitly out of scope** (document in Part B and in the SUBMISSION.md scalability section as "future work"):

- Workspaces, folders, subfolders, file manager, recycle bin, database, Redis, auth/roles, React app, PDF/DOCX/XLSX handling.
- Floating-rate, callable, puttable, amortising bonds (design keeps pricing on generic cash-flow lists so these are extensions, not rewrites).
- Ex-coupon periods, inflation-linked bonds, live market-data feeds.

**Cut List: drop in this order if you fall behind:**

1. Spring Boot API and static UI.
2. JMH (keep the custom harness).
3. Extra interpolation methods beyond LINEAR_ZERO and LOG_LINEAR_DF.
4. `30/360 Bond Basis`.
5. Schedule/discount-factor caching.
6. Demand-elasticity extras beyond arc elasticity.

**Never cut:** conventions, schedule generation, pricing, YTM, risk metrics, validation, deterministic batch, golden verification, the invariant tests, Docker + `make run`, SUBMISSION.md.

---

## A5. Domain specification

### A5.1 Conventions and dates

- Use `java.time.LocalDate` only. No time zones, no default `Locale` (use `Locale.ROOT` for all formatting).
- Schedules are generated **backward from maturity** in steps of `12/frequency` months. Apply the EOM rule if `eom=true` and maturity is the last day of its month. If `first_coupon_date` is given, it defines the first (possibly short or long) period. Accrual starts at `issue_date`.
- Payment dates are adjusted by the business-day convention and calendar. Decide whether accrual-period boundaries use adjusted or unadjusted dates. **Default: match what the QuantLib golden generator does** (adjusted schedule dates). Log the decision and expose it as a flag.
- Settlement date: use `settlement_date` if given. Otherwise `trade_date` plus `settlement_lag` business days on the bond's calendar.
- **30/360 variants differ, so name them exactly** and document which QuantLib convention each maps to. Test February month-end and 31st handling explicitly.
- Known-value anchors the tests must include:
  - ACT/ACT ISDA from 2003-11-01 to 2004-05-01 = 61/365 + 121/366 = **0.49772438…**
  - 30/360 from 2020-01-31 to 2020-03-31 = **60/360**
  - A 5-year semi-annual bond has **10** coupon periods.

### A5.2 Pricing from yield (sequential day-count compounding; updated in Section 5 per 0.5)

Let `f` be the frequency (`f = 1` for `ZERO` by default), `y` the annual nominal yield compounded `f` times per year (`1 + y/f > 0`), and `n` the number of remaining cash flows with `paymentDate > settlementDate` (cash flows on or before settlement are excluded).

```text
dt_1       = DCF(periodStart_1, payment_1, refStart_1, refEnd_1) - DCF(periodStart_1, settle, refStart_1, refEnd_1)   (if coupon bond and settle > periodStart_1)
           = DCF(settle, payment_1, refStart_1, refEnd_1)                                                             (otherwise, or for ZERO)
dt_k       = DCF(payment_{k-1}, payment_k, refStart_k, refEnd_k)                                                      k = 2..n
tau_k      = sum_{j=1..k} f * dt_j                                                                                    k = 1..n   (compounding periods from settlement)
Dirty      = sum_{k=1..n} CF_k / (1 + y/f)^tau_k
Accrued    = face * couponRate * DCF(periodStart_1, settle, refStart_1, refEnd_1)                                     (0 for ZERO or settle <= periodStart_1)
Clean      = Dirty - Accrued
CF_k       = face * couponRate * DCF(accrualStart_k, accrualEnd_k, refStart_k, refEnd_k)                              (+ face at k = n)
```

- **First-period additivity**: Computing `dt_1 = DCF(periodStart_1, payment_1) - DCF(periodStart_1, settle)` preserves `accrued + remaining = full period` even when `periodStart_1` is business-day-adjusted before `settle` under `30/360 US` (e.g. `2020-02-28 < 2020-02-29`).
- **Stub periods & ZERO ICMA**: `refStart_k, refEnd_k` are notional regular period boundaries for stub coupons; for `ZERO` with `ACT/ACT ICMA`, a 1-year reference period `[settle, settle + 1Y]` is used.
- **Superseded history**: Sections 2–4 initially used street-convention `tau_k = w + (k - 1)` with `w = DCF(settle, nextCoupon) / DCF(prevCoupon, nextCoupon)` (superseded by `D-041` in Section 4 addendum because it diverged by up to `7.945` per 100 on stubbed/business-day-adjusted schedules vs QuantLib).

Prices are quoted **per 100 face**; money amounts are `price/100 * face`. You must reproduce QuantLib's `bond.cleanPrice(y, dayCounter, Compounded, frequency, settlementDate)` for the golden cases. If a residual difference remains, document it and its cause in Part B.

### A5.3 Pricing from a yield curve (market data)

- Curve CSV: `tenor_years` or `date`, plus `zero_rate_pct`. Metadata header or config gives: `curve_date`, `compounding` (CONTINUOUS or ANNUAL), `day_count` (default ACT/365F).
- Interpolation: `LINEAR_ZERO` (default) and `LOG_LINEAR_DF`. Flat extrapolation.
- `DF(t) = exp(-z t)` or `(1+z)^-t`. `Dirty = sum_k CF_k * DF(t_k) / DF(t_settle)`.
- Supports a **parallel shift** in bps and an optional per-bond `spread_bps`.
- Curve snapshot is identified by a SHA-256 checksum recorded in the manifest. Reject a curve whose `curve_date` is incompatible with the valuation date (error `CURVE_DATE_MISMATCH`).

### A5.4 YTM solver

- Input: clean price per 100. Output: yield, iterations, status.
- Safeguarded Newton (analytic derivative) with a bisection fallback on a valid bracket. The domain is `1 + y/f > 0`. Price is strictly decreasing in `y`, so bisection is guaranteed once bracketed.
- Stop on `|P(y) - target| <= 1e-12 * max(1, target)` or on `|dy| <= 1e-14`. Max 100 iterations.
- Explicit status: `OK`, `NO_BRACKET`, `NO_CONVERGENCE`, `INVALID_PRICE`. Never return a silent wrong answer.

### A5.5 Risk metrics (yield mode, analytic)

```text
Macaulay (years)   = sum_k (tau_k/f) * PV_k / Dirty
Modified (years)   = Macaulay / (1 + y/f)
Convexity (yr^2)   = 1 / (Dirty * f^2 * (1+y/f)^2) * sum_k CF_k * tau_k * (tau_k + 1) / (1+y/f)^tau_k
DV01 (per 100)     = Modified * Dirty * 0.0001
DV01 (currency)    = DV01(per 100) * face / 100
Elasticity (price-yield) = -Modified * y        (y as a decimal; undefined at y = 0 -> warning, empty value)
```

Curve mode uses **effective** duration, convexity and DV01 via a central-difference parallel bump (default 1 bp). State this clearly in outputs. In yield mode, the invariant test compares analytic vs numerical bump values.

### A5.6 Yield shock simulator

Default shocks: -100, -50, +50, +100 bp (configurable). For each shock report: base price, shocked price (**full reprice**), absolute and % change, duration-only estimate, duration+convexity estimate, and the error of each estimate vs full reprice.

```text
dP/P ≈ -ModDur * dy + 0.5 * Convexity * dy^2
```

### A5.7 Price elasticity (two modules, ambiguity noted)

The brief says "price elasticity of demand". This is ambiguous, so deliver both and state the interpretation in SUBMISSION.md:

1. **Price-yield elasticity** (A5.5), computed for every bond.
2. **Demand elasticity:** a CLI/API function over a CSV of observations `(price, quantity)`. Compute **arc (midpoint) elasticity** between consecutive points, `((Q2-Q1)/avg(Q)) / ((P2-P1)/avg(P))`, and a **log-log OLS slope** over all points (deterministic). Handle zero or negative inputs with explicit errors.

Open question for the user to ask the campus coordinator: which meaning is intended? (See Part B, Q-001.)

### A5.8 Validation, CSV schema and outputs

**Input columns** (case-insensitive; underscores, spaces and dashes ignored; aliases from `config/column_aliases.properties`). The company's own sample file may use different headers, so the alias map and an optional `--mapping file` option are mandatory:

`bond_id, isin(opt), face_value, coupon_rate_pct, issue_date, maturity_date, first_coupon_date(opt), settlement_date | trade_date+settlement_lag, frequency, day_count, business_day_convention, calendar, eom, pricing_mode (YIELD | CURVE | PRICE_TO_YIELD), market_yield_pct, clean_price, spread_bps(opt)`

- Dates are ISO `yyyy-MM-dd`. Rates are in **percent** by default (`--rate-unit percent|decimal` flag).
- Decimal point is `.`. Reject locale-specific numbers with a clear message.

**Error codes** (row rejected; each message has `field`, plain-language `message`, `suggestion`):
`NON_POSITIVE_FACE, NEGATIVE_COUPON, BAD_DATE, MATURITY_NOT_AFTER_ISSUE, SETTLEMENT_BEFORE_ISSUE, SETTLEMENT_NOT_BEFORE_MATURITY, UNSUPPORTED_FREQUENCY, UNSUPPORTED_DAY_COUNT, UNSUPPORTED_BDC, UNKNOWN_CALENDAR, MISSING_YIELD, MISSING_PRICE, NON_NUMERIC, YIELD_OUT_OF_DOMAIN, FIRST_COUPON_INVALID, CURVE_DATE_MISMATCH, NO_BRACKET, NO_CONVERGENCE, INVALID_PRICE`

**Warning codes** (row still priced; thresholds in `config/validation.properties`, never hard-coded):
`HIGH_COUPON, NEGATIVE_YIELD, VERY_LONG_MATURITY, YIELD_FAR_FROM_COUPON, ISIN_CHECKSUM_FAIL, DUPLICATE_BOND_ID, ELASTICITY_UNDEFINED_AT_ZERO_YIELD`

**File-level errors** (the whole run fails with a non-zero exit code and a clear message): unreadable file, empty file, missing required columns, duplicate headers. These are reported separately from row errors.

**Outputs** (to `--out`):

- `priced_bonds.csv` (all metrics), `rejected_records.csv` (row number, bond_id, field, code, message, suggestion, raw line), `warnings.csv`, `batch_summary.json` + `batch_summary.txt`, `manifest.json`, `results_digest.txt`.
- **Rounding policy:** compute in `double`. Report price per 100 to 8 dp, yields to 10 dp, money amounts to 2 dp, with `RoundingMode.HALF_EVEN` through `BigDecimal` at output only. Fixed formats with `Locale.ROOT`.
- **CSV-injection guard:** any user-originated text cell starting with `=`, `+`, `-` or `@` is prefixed with `'` in output CSVs.
- The input file is never modified (verify its SHA-256 before and after).
- `manifest.json` holds: input SHA-256, curve SHA-256, engine version (project version + git SHA if available), Java version, thread count, chunk size, config snapshot, row counts, wall-clock timings per stage, throughput. Timings and timestamps live **only** in the manifest, never in result files.

### A5.9 Determinism and invariants (these are the heart of the correctness score)

1. Same input produces **byte-identical** result files across runs, thread counts (1 vs N) and chunk sizes. Compare via SHA-256 in `results_digest.txt`.
2. Use `StrictMath` for `pow/exp/log` in pricing, so results do not depend on the platform's intrinsics. Measure the speed cost and record it.
3. Output order equals input order. Never iterate a `HashMap` to produce output. Aggregates are summed in fixed order.
4. Caches (schedule, discount factor) are pure and must not change results. Test cache on vs off for equal digests.
5. `clean + accrued == dirty` (within 1e-10).
6. Price is strictly decreasing in yield (property test).
7. Price to YTM to price round trip within tolerance.
8. Par bond: coupon equals yield and settlement on a coupon date gives price 100 and accrued 0.
9. Zero-coupon closed form, and annuity closed form.
10. Analytic vs bump DV01, duration and convexity agree within a stated tolerance.
11. One bad row never stops a batch; counts always satisfy `total = priced + priced_with_warnings + rejected`.
12. Fast `double` path vs `BigDecimal` reference path agree within a documented tolerance (record max error).

---

## A6. Architecture

### A6.1 Repo layout

```text
src/main/java/com/bondforge/
├── core/
│   ├── convention/   DayCount, Frequency, BusinessDayConvention, HolidayCalendar, CalendarRegistry
│   ├── schedule/     ScheduleGenerator, CashFlow, SettlementResolver
│   ├── pricing/      YieldPricer, CurvePricer, PriceResult
│   ├── curve/        YieldCurve, Interpolator
│   ├── solver/       YtmSolver
│   ├── risk/         RiskCalculator, ShockSimulator
│   └── elasticity/   PriceYieldElasticity, DemandElasticity
├── validation/       Rules, ValidationResult, Codes
├── batch/            CsvReader, ColumnMapper, BatchRunner, ResultWriter
├── audit/            Manifest, Digest, EngineInfo
├── selfcheck/        lightweight invariant self-check run by `make run`
├── cli/              Main (no Spring)
└── api/              Spring Boot thin layer (optional)
tests/java/...        unit, edge, invariant, golden, determinism, adversarial
tests/resources/      small fixtures
data/sample/          small hand-crafted bonds + curve + observations (includes bad rows)
data/calendars/       holiday CSVs (TARGET generated from QuantLib; mark others as SAMPLE ONLY)
data/golden/          golden_prices.csv produced by scripts/gen_golden.py
```

### A6.2 CLI (no Spring) and Make targets

```text
bondforge schedule | price | batch | elasticity | gen-data | selfcheck | bench | verify
make build | test | run | serve | bench | golden | clean
```

`make run` = Docker build, then run: generate a seeded stress file (default 50k rows), run the batch on the committed sample plus the stress file, print the summary, run the self-check (determinism 1 vs N threads, key invariants), and exit with 0 only if all pass. The full test suite runs in `make test`, not in `make run`, to protect the 3-minute budget.

### A6.3 Extensibility (live-defense requirement)

Adding a new day count, frequency, business-day rule, calendar or interpolation method must be a **small, local change** (one class or enum entry + one test). Write the "how to add X" recipe in the README. The evaluators will ask for exactly this live.

### A6.4 Concurrency

Chunked pipeline: read a chunk (default 8192 rows), price rows in parallel on a fixed-size pool (default = available cores), write results in input order. Memory stays bounded for 1M+ rows. Thread count and chunk size are configurable.

---

## A7. THE FIVE SECTIONS

### SECTION 1: Foundation, reproducible pipeline, conventions, schedules (about 25 min)

**Build:**

1. `git init`, `.gitignore`, folder skeleton (A2.6, A6.1), `pom.xml` (Java 21, all plugins and deps pinned, maven-enforcer: no SNAPSHOT, plugin versions required, dependency convergence), `Makefile`, multi-stage `Dockerfile` (pinned tags; build stage compiles and packages, runtime stage runs the CLI), README stub.
2. **Get the pipeline green FIRST:** a trivial `selfcheck` that prints the engine version, run via `make run` inside Docker. If Docker is not available on this machine, record that in Part B, verify with plain Maven, and flag it to the user in the report.
3. Convention classes: `Frequency`, `DayCount` (interface + 6 implementations, registry by name), `BusinessDayConvention`, `HolidayCalendar` (WEEKENDS + CSV loader, registry), EOM handling, `SettlementResolver`.
4. `ScheduleGenerator`: backward generation, stubs via `first_coupon_date`, EOM, adjustments, zero-coupon, monthly; produces `CashFlow` list with accrual start/end, payment date, amount, fraction.
5. CLI command `schedule` that prints a readable table.
6. Add `data/calendars/` samples (a WEEKENDS-only default plus one holiday CSV; mark it SAMPLE ONLY if not QuantLib-generated).

**Definition of Done:** `make run` works from a clean state in Docker; at least **40 tests** pass; the tests include the known-value anchors (A5.1) and jqwik properties (dates strictly increasing; last payment equals adjusted maturity; flow count matches the expected formula; sum of ICMA regular accrual fractions equals periods/f).

**Record these numbers in Part B (with commands):** test count and pass/fail; cold `make run` wall time; Docker image size; schedule generations per second (quick measurement, single thread).

**Manual observation checklist for the user (print exact commands + expected output in the report):**

- `make run` succeeds.
- `bondforge schedule` for a 5-year semi-annual bond shows 10 periods; a 31st-of-month EOM example; a weekend-adjusted example; a zero-coupon example.
- `git diff --stat section-1` and `tree` or file list.

### SECTION 2: Pricing, YTM, risk, curve, elasticity, shocks (about 25 min)

**Build:** A5.2 to A5.7 in full. Plus:

- `PriceResult` with dirty, clean, accrued, cash-flow PVs, risk metrics.
- CLI `price` command (single bond via flags or JSON): prints cash-flow table, prices, YTM if price given, risk metrics, shock table. CLI `elasticity`.
- Fast `double` path in `src/`. **BigDecimal reference pricer in tests** (`tests/java/.../reference`) for parity tests.
- Document the YTM solver bracket strategy in code comments (short).

**Definition of Done:** at least **60 additional tests**; at least **8 jqwik properties with 1000+ tries each** covering A5.9 items 5 to 10; negative-yield, zero-yield, extreme-yield, solver-failure and zero-coupon cases covered; repeated-run bitwise-equality test passes.

**Record these numbers:** test and property counts; max relative error analytic vs bump (DV01, duration, convexity); max YTM round-trip error; average and max solver iterations over a random sample; max `double` vs `BigDecimal` error over at least 200 cases; quick latency estimate per bond (mean µs, after warm-up); cost of `StrictMath` vs `Math` if measured.

**Manual observation checklist:** `bondforge price` for (a) a par bond (price 100.000…), (b) a zero-coupon bond, (c) a discount bond solved to YTM, (d) a curve-priced bond with a +50 bp shift; show the shock table where duration+convexity is closer than duration alone; `bondforge elasticity` on a small observations file.

### SECTION 3: Validation, batch pipeline, data generator, sample data, `make run`, thin API/UI (about 25 min)

**Build:** A5.8, A6.2 and A6.4.

1. Column mapper with the alias file and `--mapping`; validation rules and codes; file-level error handling; percent/decimal unit flag.
2. Chunked parallel batch runner with row-level outcomes; all output files; manifest; digest; CSV-injection guard.
3. `gen-data`: seeded generator producing diverse bonds across **all** conventions, frequencies, calendars, pricing modes, with a configurable invalid-row rate and some warning-triggering rows.
4. `data/sample/`: a small hand-crafted file (about 50 to 200 rows) with intentional errors and warnings, a sample curve, an observations file. These must exercise every error and warning code at least once.
5. `selfcheck` command and the full `make run` flow (A6.2).
6. **Last, and cut first if short on time:** Spring Boot thin API (`POST /api/price`, `POST /api/batch`, `GET /api/health`) + one static HTML page (single bond form, cash-flow table, shock table). It must not slow `make run` or break the Docker build. `make serve` starts it.

**Definition of Done:** at least **30 additional tests** including: each error and warning code triggered; file-level failures; one bad row does not stop the batch; output order equals input order; **1 thread vs N threads produce identical `results_digest`**; different chunk sizes produce identical digest; input file hash unchanged; counts invariant (A5.9 item 11); CSV-injection guard.

**Record these numbers:** rows/sec at 1 thread and at N threads for the 50k stress file (state N and the CPU); counts of priced/warned/rejected; digest equality evidence (print both digests); `make run` total wall time cold and warm.

**Manual observation checklist:** run `make run`, then open `out/` and inspect `rejected_records.csv` (clear messages), `warnings.csv`, `batch_summary.txt`, `manifest.json`; run the batch twice and show identical digests; run with a deliberately broken CSV (missing column) and show the file-level error.

### SECTION 4: Independent verification, adversarial testing, benchmarks (about 20 min)

**Build:**

1. `scripts/gen_golden.py`: pinned QuantLib (`pip` with an exact version in `scripts/requirements.txt`), a seeded grid of **at least 300 cases** covering all day counts, frequencies, BDCs (including a few EOM/stub cases), positive, zero and negative yields, discount/par/premium bonds, short and long maturities. Outputs `data/golden/golden_prices.csv` with inputs + QuantLib clean, dirty, accrued, YTM (from price), modified duration, convexity. Also export the TARGET holiday dates into `data/calendars/TARGET.csv`. Commit the generated files.
2. JUnit `GoldenVerificationTest` reading the CSV and comparing within **explicit, documented tolerances** per metric. The tolerance table goes in Part B. Any mismatch is investigated and the cause recorded, not hidden by loosening tolerances.
3. **Fallback if QuantLib will not install or run:** record the failure in Part B, then use closed-form cases + the BigDecimal reference + textbook examples, and tell the user clearly in the report. Do not fake a golden file.
4. Adversarial test suite: garbage and truncated CSVs, BOM, CRLF vs LF, quoted commas, huge face values, rate = 0, dates 1900 to 2200, Feb 29 issuance/maturity, settlement exactly on a coupon date, maturity next day, NaN/Infinity/empty strings, duplicate IDs, 100-year bonds, yield at the domain boundary.
5. Benchmark harness (`bondforge bench`, `make bench`), fixed seed, warm-up discarded, environment info script `scripts/env_info.sh` capturing CPU model, cores, RAM, OS, Java version and JVM flags:
   - per-bond latency percentiles **p50/p95/p99** (pricing, YTM, schedule), after warm-up;
   - throughput vs threads (1, 2, 4, 8, max);
   - **scaling check:** 100k vs 1M rows (10×), with stage breakdown (parse, validate, price, write) and peak heap;
   - **baseline comparison:** BigDecimal path vs fast path (speedup and max error); schedule/DF cache on vs off (only if the cache exists);
   - the exact command for each number.
6. Fix only **measured** hot spots (at least 20% gain), and re-run the determinism and golden tests after any optimisation.

**Definition of Done:** golden test passes (or the fallback is documented); adversarial suite passes with no crashes (bad input yields a clear error, never an uncaught exception); benchmark table in Part B with full environment parameters.

**Record these numbers:** golden case count, pass rate, max deviation per metric; adversarial test count; the full benchmark table; the identified bottleneck at 10× and its proposed remediation.

**Manual observation checklist:** show the golden test summary, the first 5 golden rows next to the engine's output for the same inputs, the benchmark table, and a deliberately corrupted input run to show graceful failure.

### SECTION 5: Hardening, documentation, submission package, defense sheet (about 15 min)

**Build:**

1. `README.md`: one-command run at the top; architecture and execution flow diagram (ASCII); CLI reference; config files; how to add a day count / frequency / calendar / interpolation (the live-defense recipes); pinned versions table; `make test`, `make bench`, `make golden`.
2. `SUBMISSION.md`: follow the template (A9), **800 words maximum** (check with `wc -w`, aim for 780 or fewer). Leave the header fields for the user as clearly marked placeholders (name, roll, repo URL, commit hash). Fill the AI Audit Log only from the **real** entries in Part B.
3. Append a **Defense Prep Sheet** to Part B: the likely live modifications and exactly where and how to change each, including: add a new day count; add a frequency (e.g. bi-monthly); change the rounding policy; add a new interpolation; handle a holiday calendar change; support negative yields explicitly; add an amortising principal schedule; change settlement lag rules; explain why `StrictMath`; explain the solver's safeguards; explain the determinism proof; explain the 10× bottleneck. Include a plain-English 3-sentence explanation of each module.
4. Final verification from a **fresh clone in a temp directory**: `make run` cold, wall time recorded (must be at most 180 s, target at most 150 s); `make test` green; dependency pin audit (no ranges/LATEST/RELEASE; enforcer passes; Dockerfile tags pinned; `requirements.txt` pinned); repo tree matches A2.6; no TODO/FIXME/dead code; `git status` clean.
5. Print the final commit SHA for the user. **Do not** make further commits after the user says they froze.

**Definition of Done:** everything in item 4 passes; SUBMISSION.md at most 800 words with all 8 sections; Part B complete.

**Manual observation checklist:** run the fresh-clone check, show the `wc -w` result, read the SUBMISSION.md summary, show the Defense Prep Sheet.

---

## A8. Section Report template (print this at the end of every section, then STOP)

```text
=== SECTION N REPORT ===
Status: DONE | DONE WITH GAPS | BLOCKED
Time spent: __ min (box: __ min)

1. What was built (5 to 10 bullets, plain language)
2. Files created/modified (git diff --stat vs previous tag)
3. Tests: total __, passed __, failed __  (command: ...)
4. Numbers recorded (table; each with its command)
5. Decisions made (IDs, one line each)
6. Failures/surprises (IDs) and how they were fixed
7. AI mistakes found in my own work this section (honest; "none found" is allowed)
8. Deviations from project.md and why
9. Questions for the user
10. MANUAL OBSERVATION CHECKLIST: exact commands + what the user should see
11. Cut-list items used or at risk
Waiting for: APPROVED SECTION N
```

## A9. SUBMISSION.md template (800 words maximum, strict)

```text
# Submission Header: Problem 1: High-Precision Bond Pricing Engine
Candidate Name: [USER TO FILL]
Institution & Roll Identifier: [USER TO FILL]
GitHub Repository Link: [USER TO FILL]
Target Commit Hash: [USER TO FILL]

1. Problem Definition
2. Solution Approach with use case (step-by-step from the user's point of view; decision trade-offs and rationale)
3. User Interface Design (CLI first; thin API/UI if built)
4. System Architecture & Technical Approach (math formulation: A5.2 to A5.7; data structures, algorithms, why they fit the workload)
5. Invariants, Concurrency & Edge Conditions (A5.9 + the adversarial cases actually tested)
6. Empirical Benchmarks & Performance Metrics (real numbers from Part B + full environment parameters + baseline assumptions)
7. Trade-Off Analysis & Scalability Limits (explicit trade-offs; the exact bottleneck at 10x and the remediation architecture; future work: persistence, workspace/folder layer, distributed batch)
8. AI Assistance Audit Log (tools used; at least one REAL flawed-logic or bug instance with diagnosis and fix, taken from Part B)
```

State the price-elasticity interpretation explicitly in section 1 or 4.

---

# PART B: LIVING LOG (append-only)

> Rules: never delete or rewrite earlier entries. Add new entries at the end of the relevant table with a local time `HH:MM`. Every number must name the command that produced it.

## B0. Project metadata

| Item | Value |
|---|---|
| Build start time (local) | 2026-12-06 11:34 IST |
| Submission deadline (Sunday 5:00 PM IST) | _user fills_ |
| Machine (CPU / cores / RAM / OS) | 11th Gen Intel(R) Core(TM) i5-1155G7 @ 2.50GHz / 4 cores (8 logical) / 15.79 GiB RAM / Windows 11 Home Single Language |
| Docker available? | Yes (Docker 29.8.2 via Docker Desktop; GNU `make` and host `mvn`/JDK 21 are not on Windows PATH, so Docker targets run via `docker build`/`docker run`) |
| Python and QuantLib available? | Host Python 3.12.1 (no QuantLib); pinned `python:3.12.8-slim` + `QuantLib==1.36` in `scripts/Dockerfile.golden` |
| Pinned versions (Java, Maven, Spring Boot, JUnit, jqwik, commons-csv, base images, QuantLib) | Java 21 (`maven:3.9.9-eclipse-temurin-21-alpine` builder, `eclipse-temurin:21.0.6_7-jre-alpine` runtime), Maven 3.9.9, Spring Boot: none in Section 1, JUnit 5.11.4, jqwik 1.9.2, commons-csv 1.12.0, maven-enforcer 3.5.0, maven-compiler 3.13.0, maven-surefire 3.5.2, maven-shade 3.6.0, maven-jar 3.4.2, maven-resources 3.3.1, maven-clean 3.4.0, maven-install 3.1.3, maven-deploy 3.1.3, maven-site 3.21.0 |
| Tools used (for the AI audit) | Claude (planning, this spec, scope decisions); Antigravity agent (code generation; model: Gemini) |

## B1. Decision log

| ID | Decision | Rationale | Alternatives rejected |
|---|---|---|---|
| D-001 | Deliver Problem 1 only, derived from the original BondForge idea | User's chosen problem and original idea | Other problems |
| D-002 | Cut workspace/folders, file manager, PostgreSQL, Redis, MinIO, auth, React, PDF/DOCX/XLSX | Not scored by the brief; extra containers add startup-failure risk; 2-hour limit. Moved to "future work" in SUBMISSION.md | Keeping a lite folder layer |
| D-003 | Java 21 + Maven single module; core is pure Java; Spring Boot only as an optional thin API | User wants Java/Spring; the core stays testable, fast and defensible; a CLI-first `make run` avoids server hang risks | Spring-only monolith |
| D-004 | Tests live in `tests/` (Maven `testSourceDirectory=tests/java`) | Required repo layout | Default `src/test` |
| D-005 | `StrictMath` for pow/exp/log | Bit-reproducible results across platforms (determinism pillar); the speed cost will be measured | `Math` intrinsics |
| D-006 | `double` fast path + `BigDecimal` reference path (tests) with a documented tolerance | "High-precision" and "high-throughput" are both required; the max error is evidence | `BigDecimal` everywhere (slow, no fractional powers) |
| D-007 | Own safeguarded Newton + bisection YTM solver | Deterministic, fast, about 50 lines, easy to defend; avoids a library dependency | Commons Math BrentSolver |
| D-008 | QuantLib used **offline** via Python to generate a committed golden CSV | Independent oracle without Python in the container; avoids fragile Java bindings | Runtime JNI/SWIG, JQuantLib |
| D-009 | Yield **curve** pricing is in scope (market data) | The brief says "handles market data"; a flat yield alone is weak | Flat yield only |
| D-010 | Deliver both price-yield elasticity and demand elasticity | The brief wording is ambiguous; cheap to cover both; confirm with the coordinator (Q-001) | Pick one silently |
| D-011 | CSV column aliases + `--mapping` + percent default with unit flag | The company's sample data schema is unknown; must not fail on header differences | Strict single schema |
| D-012 | `make run` is non-server and exits; the full test suite is in `make test` | 3-minute budget; evaluators need a command that finishes | Starting the API in `make run` |
| D-013 | Results byte-identical across runs/threads; timings only in the manifest | Determinism proof via SHA-256 digest | Embedding timestamps in outputs |
| D-014 | Custom benchmark harness (warm-up, seed, percentiles); JMH only as a stretch | Lower build risk in a 2-hour window | JMH first |
| D-015 | Holiday calendars are data-driven CSVs; the authoritative TARGET file is generated from QuantLib; others are marked SAMPLE ONLY | No hard-coded holidays; extensible live | Hard-coded calendars |
| D-016 | Rounding at output only (price/100 to 8 dp, yield to 10 dp, money to 2 dp, HALF_EVEN) | One clear, defensible policy | Rounding mid-calculation |
| D-017 | Accrual boundaries default to adjusted dates, matching the QuantLib golden generator (provisional; agent confirms and logs) | Needed for golden parity | Unadjusted accrual |
| D-018 | `core` must not import Spring (checked by a simple test scanning sources for `org.springframework`) | Clean modularity at zero extra dependency cost | ArchUnit |
| D-019 | Pricing operates on generic cash-flow lists | Future amortising/step-up/callable bonds become extensions, not rewrites | Bullet-only special-casing |
| D-020 | Unsupported features documented, not half-built (callable, floating, amortising, ex-coupon) | Brief rewards correctness over breadth | Partial implementations |
| D-021 | `11:36` Use `maven-shade-plugin:3.6.0` to package `target/bondforge.jar` uber-JAR for runtime container | Single-file `java -jar` execution with zero runtime classpath scripts | Separate `target/lib/` copy |
| D-022 | `11:53` Place `SettlementResolver` in `com.bondforge.core.schedule` per A6.1 layout | Matches A6.1 architecture diagram (`schedule/ SettlementResolver`) | Placing in `core/convention` |
| D-023 | `11:53` `ScheduleGenerator` keeps `issueDate` unadjusted as period-1 `accrualStart` and adjusts coupon/maturity boundaries when `adjustedAccrual=true` | Matches A5.1 ("Accrual starts at `issue_date`") and prevents 1-day bond date collapse over weekends | Adjusting `issueDate` too |
| D-024 | `11:56` Pre-warm `surefire-junit-platform` during Dockerfile `builder` stage via `-Dtest=SelfCheckTest` | `mvn dependency:go-offline` omits dynamic Surefire providers; ensures `make test` runs offline | Downloading Surefire at `make test` time |
| D-025 | `12:05` Zero-coupon compounding frequency defaults to `f=1` (annual, configurable via `--zero-freq`) with `tau_1 = f * DCF(settle, maturity)` | Matches zero-coupon closed form `100/(1+y)^T` and prompt anchor | `w = DCF(settle, mat)/DCF(issue, mat)` |
| D-026 | `12:05` Cash flows with `paymentDate <= settlementDate` are excluded from pricing and PV tables | Standard ex-coupon-on-payment-date convention; ensures `accrued=0` on coupon dates | Strict `<` |
| D-027 | `12:05` In first/stub periods, previous coupon is `firstRemaining.accrualStart()`, `w = DCF(settle, nextCoupon, refStart, refEnd) / DCF(prevCoupon, nextCoupon, refStart, refEnd)` | Consistent with A5.2 and ICMA Rule 251 notional reference periods | `w = f * DCF(settle, nextCoupon)` |
| D-028 | `12:06` Effective risk in curve mode uses central-difference parallel bump `1.0 bp` (`DEFAULT_BUMP_BP`), configurable | Standard market 1 bp bump balancing truncation and cancellation error | Forward-only bump or 10 bp |
| D-029 | `12:07` Implement self-contained DECIMAL128 `BigDecimalReferencePricer` (`ln`/`exp`/`pow`) in `tests/.../reference` | 34-digit parity with zero extra Maven dependencies (keeps cold Docker build at 90.40 s) | External `big-math` dependency |
| D-030 | `12:16` Optional column defaults live in `config/column_aliases.properties` (`face=100`, `freq=SEMI_ANNUAL`, `dc=30/360 US`, `bdc=MODIFIED_FOLLOWING`, `cal=WEEKENDS`, `eom=false`, `lag=0`, `spread=0`) | Config-driven defaults, never hard-coded | Rejecting rows with omitted optional columns |
| D-031 | `12:17` Infer `pricing_mode` when absent: `clean_price` -> `PRICE_TO_YIELD`, else `market_yield_pct` -> `YIELD`, else `--curve` -> `CURVE`, else `MISSING_YIELD` | Tolerates heterogeneous CSV schemas | Requiring `pricing_mode` column always |
| D-032 | `12:17` Default chunk size `8192` rows, default threads `availableProcessors()` | Bounded memory for 1M+ rows with low pool overhead | Unbounded in-memory list |
| D-033 | `12:18` Measure per-chunk wall-clock stage timings: `parse`, `validate`, `price`, `write` in `manifest.json` | Clear bottleneck attribution without polluting result files | Single total timer |
| D-034 | `12:18` Catch unexpected per-row `Throwable` in `BatchRunner`, log to stderr, emit `REJECTED` row with `INTERNAL_ERROR` | Row-level resilience without hiding bugs | Crashing batch or silent drop |
| D-035 | `12:24` Apply Cut List #1 (drop optional Spring Boot API/UI) in Section 3 | Keeps cold Docker build at 126.84 s (< 150 s target) within 25-min box | Adding Spring Boot deps |
| D-036 | `12:32` `CURVE_DATE_MISMATCH` rejects only if `settlement_date < curve_date` or `settlement_date > curve_date + curve_max_age_days` (`config/validation.properties`, default 10) | Real curves are as of one date and bonds settle T+1/T+2 later | Requiring `settlement == curve_date` |
| D-037 | `12:33` Isolate QuantLib golden generator in `scripts/Dockerfile.golden` (`python:3.12.8-slim` + `QuantLib==1.36`) | Keeps main runtime image Python-free and cold `make run` fast | Installing QuantLib in main Dockerfile |
| D-038 | `12:37` `YieldPricer` supports optional `quantLibCompounding=true` (sequential `f * dc.yearFraction(prevDate, payDate)`), while default remains A5.2 street convention | Preserves A5.2 street closed form while enabling exact QuantLib golden parity | Overwriting street convention |
| D-039 | `12:36` `ScheduleGenerator` adjusts `accrualDates[0]` (`issueDate`) when `adjustedAccrual=true` (guarded for 1-day bonds), matching QuantLib `Schedule` | Fixed `1.34e-2` accrued mismatch on weekend-issued `GLD-0022`; achieved 320/320 accrued parity | Leaving `issueDate` unadjusted |
| D-040 | `12:42` Fuse `validate + price + CSV formatting` into chunked worker slices with 64 KB `BufferedWriter` | Cut 50k `/tmp` `write_ms` from 794–1523 ms to 53.9 ms; 4.43x speedup at 8T with identical D2 digest | Twice-per-chunk `invokeAll` + serial `BigDecimal` formatting |
| D-041 | `13:00` Unify `YieldPricer`, `YtmSolver`, `batch`, `selfcheck`, `verify`, and `GoldenVerificationTest` on a single production pricing path (sequential day-count compounding `runningTau += f * dtYears`); delete street branch | Eliminates verification-vs-production divergence and dead code; matches A5.2 closed-form anchors and 309/320 QuantLib golden cases at strict `1e-8` | Maintaining dual `quantLibCompounding` mode |
| D-042 | `13:01` Remove `RESIDUAL_*_TOL` (`0.05`) from `GoldenVerifier`; enforce strict `1e-8`/`1e-9`/`1e-5` on 309/320 cases and explicit per-category bounds on 11 proven Category-3 QuantLib-detail IDs | Prevents masking real bugs (`GLD-0135`, `Thirty360.USA`) under a blanket envelope | Blanket `0.05` tolerance |
| D-043 | `13:01` `ScheduleGenerator` snaps `firstCouponDate` to month-end when `eom=true` and `maturityDate` is EOM | Matches QuantLib `Schedule` (`GLD-0135` `2020-09-05` -> `2020-09-30`, fixing `1.3e-2` clean-price mismatch) | Leaving `firstCouponDate` unsnapped |

## B2. Known risks to watch

- Docker cold build time with Spring Boot dependencies (measure in Section 1; drop Spring from the default build if it threatens the 3-minute budget).
- QuantLib pip install may fail on some platforms.
- ACT/ACT ICMA needs reference-period logic. 30/360 variants differ on February and 31st handling.
- Stub periods and EOM interaction with business-day adjustment.
- `BigDecimal` has no fractional `pow`; use the reference-library approach in tests.
- Parallel floating-point summation order (keep aggregates in fixed order).
- The company's sample CSV schema is unknown (aliases and mapping mitigate this).

## B3. Failure log

| ID | Time | Section | What failed | Root cause | Fix | Time lost |
|---|---|---|---|---|---|---|
| F-001 | 11:36 | 1 | `docker info`/`docker build` failed (`dockerDesktopLinuxEngine` pipe missing) | Docker Desktop was stopped, and `Start-Process` in a non-daemon shell cleaned up child processes on exit | Started Docker Desktop inside a daemon background shell so the daemon remains running | 3 min |
| F-002 | 11:48 | 1 | `docker build` aborted pulling `maven:3.9.9-eclipse-temurin-21-alpine` (`unexpected EOF` at 123.7 MB) | Transient network drop during BuildKit layer pull | Pulled image directly with `docker pull` and re-ran `docker build` | 4 min |
| F-003 | 11:55 | 1 | `mvn test` failed in `bondforge-test` (46 run, 3 failed) | Hand-calculated test expectation errors in `DayCountTest` and non-EOM input generation in `ScheduleProperties` (see B4) | Fixed test assertions and EOM property input alignment; re-ran (46/46 passed) | 2 min |
| F-004 | 12:09 | 2 | `mvn test` failed in `bondforge-test` (119 run, 1 failed, 4 errors) | jqwik `@DoubleRange` default scale=2 rejected `0.005`/`0.0001`, and `YtmSolverTest` used absolute `1e-10` instead of A5.4 relative tolerance (see B4) | Added `@Scale(3)`/`@Scale(4)` and relative round-trip tolerance; re-ran (119/119 passed) | 2 min |
| F-005 | 12:20 | 3 | `BatchPipelineTest.headerAliasesCustomMappingAndDecimalRateUnit` failed | `decimalFile` omitted `business_day_convention`, defaulting to `MODIFIED_FOLLOWING` vs `canonical`'s `UNADJUSTED` (see B4) | Added `UNADJUSTED` to `decimalFile`; re-ran (150/150 passed) | 1 min |
| F-006 | 12:35 | 4 | `gen_golden.py` failed with `TypeError` in `ql.FixedRateBond` | Passed `ql_cal` as arg 2 instead of `faceAmount` (`100.0`) | Removed `ql_cal` arg from `ql.FixedRateBond` | 1 min |
| F-007 | 12:35 | 4 | `GoldenVerificationTest` initially passed `127/320` clean, `319/320` accrued (`GLD-0022`) | Real bug in `ScheduleGenerator` (`AI-006`), `TARGET.csv` ended at 2040 (`AI-007`), `Thirty360.USA` vs `NASD` (`AI-007`), and A5.2 street vs QuantLib sequential compounding | Fixed `ScheduleGenerator`, extended `TARGET` to 1990–2060, used `Thirty360.NASD`, added `quantLibCompounding` mode (`320/320` accrued, `306/320` strict `1e-8`, `320/320` within documented envelope) | 6 min |

## B4. AI mistakes log (feeds SUBMISSION.md section 8; real entries only)

| ID | Time | Section | What the AI produced (wrong logic/assumption/bug) | How it was detected | Diagnosis | Fix |
|---|---|---|---|---|---|---|
| AI-001 | 11:55 | 1 | Wrote wrong expected values in `DayCountTest.thirty360Us31stOfMonthMatrix`: `30/360` for `2023-01-31` to `2023-02-28`, and `31/360` for `2023-03-30` to `2023-04-30` | JUnit test failure (`0.083333` vs `0.077778`; then `0.086111` vs `0.083333`) | Misapplied Feb EOM rule (`m1==2` required to adjust `d2=28`) and assumed April had 31 days | Fixed expectations to `28/360` and `30/360`; `Thirty360UsDayCount` implementation was correct |
| AI-002 | 11:55 | 1 | `ScheduleProperties` generated arbitrary `day in 1..28` with `eom=true` assuming no stub periods would occur | jqwik falsified with counterexample `2000-02-28` to `2001-02-28` (`ANNUAL`, `eom=true`) producing 2 periods | Leap year 2000 has Feb 29, so `2000-02-28` is 1 day before EOM whereas `2001-02-28` is EOM, creating a 1-day short first stub | Snapped `issue` and `maturity` to month-end when testing regular `eom=true` schedules in `ScheduleProperties` |
| AI-003 | 12:09 | 2 | `YtmSolverTest.randomSampleSolverStatsAndRoundTrip` asserted absolute round-trip error `< 1e-10` on high-price bonds (`dirty ~ 350` at `-2%` yield) | JUnit failure at `YtmSolverTest:109` | `YtmSolver` stops at `1e-12 * max(1, targetDirty)` per A5.4 (`~3.5e-10` when `targetDirty=350`); test checked absolute `1e-10` | Updated test assertion to `err <= 1e-11 * Math.max(1.0, p.dirtyPer100())` (max observed `1.467e-10`) |
| AI-004 | 12:09 | 2 | Used jqwik `@DoubleRange(min=0.005, ...)` and `0.0001` without `@Scale` | jqwik threw `Decimal value 0.005 cannot be represented with scale 2` | jqwik defaults `@DoubleRange` scale to 2 decimal places | Added `@Scale(3)` / `@Scale(4)` on the affected parameters |
| AI-005 | 12:20 | 3 | `BatchPipelineTest.headerAliasesCustomMappingAndDecimalRateUnit` omitted `business_day_convention` in `decimalFile` while comparing digest against `canonical` (`UNADJUSTED`) | JUnit assertion failed (`358fd4f9...` vs `3d5e64ed...`) | `decimalFile` picked up `default.business_day_convention=MODIFIED_FOLLOWING` from `column_aliases.properties`, shifting Saturday `2022-01-15` to `2022-01-17` | Added `business_day_convention=UNADJUSTED` to `decimalFile` |
| AI-006 | 12:35 | 4 | `ScheduleGenerator` kept `accrualDates[0]` (`issueDate`) unadjusted even when `adjustedAccrual=true` (D-023) | `GoldenVerificationTest` `GLD-0022` (`issue=2019-12-21` Sat, `FOLLOWING`) showed `dAcc=1.340e-02` | QuantLib `Schedule` adjusts `dates_[0]` (`2019-12-21` -> `2019-12-23`), whereas our `ScheduleGenerator` skipped `accrualDates[0]` | Adjusted `accrualDates[0]` when `adjustedAccrual=true`; `accrued` parity jumped to `320/320` (`max 4.938e-13`) and baseline digest updated `D1 -> D2` |
| AI-007 | 12:35 | 4 | `gen_golden.py` exported `TARGET` only for `2000–2040` and mapped `30/360 US` to `Thirty360.NASD` (which lacks Feb EOM `29->30` rule) | `GoldenVerificationTest` flagged `GLD-0020` (maturing `2053`) and `GLD-0018/0120/0210` (`30/360 US` Feb-29 crossing) | `Thirty360.USA` implements the Feb EOM rule (`dayCount(2020-02-29, 2021-02-26)=356`), whereas `Thirty360.NASD` gave `359`; 30y bonds matured past `2040` | Extended `TARGET.csv` to `1990–2060` and mapped `30/360 US` to `Thirty360.USA` |
| AI-008 | 12:57 | 4 | `ScheduleGenerator` did not snap `firstCouponDate` to EOM when `eom=true` and `maturityDate` is EOM | `GoldenVerificationTest` `GLD-0135` (`eom=true, fc=2020-09-05`) showed `1.3e-2` clean-price mismatch | QuantLib `Schedule` snaps `firstDate` (`2020-09-05` -> `2020-09-30`) under `eom=true`, whereas `ScheduleGenerator` kept `2020-09-05` | Snapped `firstCouponDate` to month-end when `applyEom` is true (`D-043`); `GLD-0135` now passes at `1e-8` |
| AI-009 | 12:58 | 4 | Left `batch`/`selfcheck` on A5.2 street compounding while `verify` used `quantLibCompounding=true` behind a `0.05` residual envelope | User review of Section 4 `verify` output (`306/320` strict) | Verification tested a different code path than production, and the `0.05` envelope hid `GLD-0135` + `Thirty360.USA` bugs | Unified all paths on one production pricer (`D-041`), removed `RESIDUAL_*_TOL` (`D-042`), and documented remaining exemptions |
| AI-010 | 13:15 | 2–5 | **Biggest mistake**: Section 2 street-convention pricing (`tau_k = w + k - 1`) passed all self-written tests (hand anchors, jqwik properties, `BigDecimal` parity at `1.7e-12`), yet differed from QuantLib by up to `7.945` per 100 on `191/320` golden cases (stubbed & business-day-adjusted schedules) | Independent QuantLib 1.36 oracle in Section 4 | Self-written tests and `BigDecimalReferencePricer` shared the same schedule/exponent assumptions, proving only arithmetic, not market conventions | Switched production to sequential day-count compounding (`D-041`) + QuantLib first-period `DC(start, pay) - DC(start, settle)` (Section 5 `0.1`). **Rule learned: always verify against an independent oracle, never only against your own reference.** |

## B5. Test and numbers ledger (each number needs its command)

### Section 1

| Metric | Value | Command |
|---|---|---|
| Tests (total / passed / failed) | 46 / 46 / 0 (42 JUnit tests + 4 jqwik properties × 1000 tries = 4000 property checks) | `docker build --target builder -t bondforge-test:1.0.0 . && docker run --rm bondforge-test:1.0.0 mvn test` |
| Cold `make run` time | 113.17 s (`docker build --no-cache` + `selfcheck`) | `docker build --no-cache -q -t bondforge:1.0.0 . && docker run --rm bondforge:1.0.0 selfcheck` |
| Docker image size | 284 MB disk usage (73.7 MB content size) | `docker image ls bondforge:1.0.0` |
| Schedules per second (1 thread) | 167,476.0 schedules/sec (20k warmup, 200k measured, 1194.20 ms) | `docker run --rm bondforge:1.0.0 bench schedule` |

### Section 2

| Metric | Value | Command |
|---|---|---|
| Tests (total / passed / failed) | 119 / 119 / 0 (73 new + 46 Section 1) | `docker build --target builder -t bondforge-test:1.0.0 . && docker run --rm bondforge-test:1.0.0 mvn test` |
| jqwik properties (count x tries) | 10 new × 1000 tries (14 total × 1000 = 14,000 checks) | `docker run --rm bondforge-test:1.0.0 mvn test` |
| Max rel. error analytic vs bump (DV01 / duration / convexity) | 1.563e-09 / 1.563e-09 / 4.269e-08 | `docker run --rm bondforge-test:1.0.0 mvn -Dtest=PricingAndRiskTest test` |
| Max YTM round-trip error | 1.467e-10 (200 random cases) | `docker run --rm bondforge-test:1.0.0 mvn -Dtest=YtmSolverTest test` |
| Solver iterations (avg / max) | 5.79 / 8 (200 random cases) | `docker run --rm bondforge-test:1.0.0 mvn -Dtest=YtmSolverTest test` |
| Max double vs BigDecimal error (n cases) | 1.734e-12 (250 random cases) | `docker run --rm bondforge-test:1.0.0 mvn -Dtest=PricingAndRiskTest test` |
| Mean latency per bond (µs, warm) | 1.3696 µs (`StrictMath`, 50k warmup, 200k measured) | `docker run --rm bondforge:1.0.0 bench price` |
| StrictMath vs Math cost | 1.3696 µs vs 0.5830 µs (+134.93% overhead for `StrictMath`) | `docker run --rm bondforge:1.0.0 bench price` |
| Cold Docker build + `selfcheck` (Section 2) | 90.40 s | `docker build --no-cache -q -t bondforge:1.0.0 . && docker run --rm bondforge:1.0.0 selfcheck` |

### Section 3

| Metric | Value | Command |
|---|---|---|
| Tests (total / passed / failed) | 150 / 150 / 0 (31 new + 119 earlier) | `docker build --target builder -t bondforge-test:1.0.0 . && docker run --rm bondforge-test:1.0.0 mvn test` |
| Rows/sec at 1 thread / N threads (N = 8, 4c/8t i5-1155G7) | 11,032.64 rows/sec (4,532.0 ms) / 12,118.35 rows/sec (4,126.0 ms) | `docker run --rm -v "d:\Yubi\out:/app/out" bondforge:1.0.0 selfcheck` |
| Stress file counts (priced / warned / rejected) | 46,406 / 1,988 / 1,606 (total 50,000); Sample: 22 / 7 / 17 (total 46) | `docker run --rm -v "d:\Yubi\out:/app/out" bondforge:1.0.0 selfcheck` |
| Digest at 1 thread vs N threads (equal?) | `15ae4744e3ac3693de0b036b325fc1aa1819326d96570f18b18e0a4d52f22133` == `15ae4744e3ac3693de0b036b325fc1aa1819326d96570f18b18e0a4d52f22133` (EQUAL) | `out/stress_1/results_digest.txt` vs `out/stress_N/results_digest.txt` |
| Stage timings (50k stress, 1T / 8T) | 1T: parse=262.9ms validate=114.0ms price=2957.3ms write=1104.7ms \| 8T: parse=491.7ms validate=259.5ms price=1456.6ms write=1818.5ms | `out/stress_1/manifest.json` & `out/stress_N/manifest.json` |
| `make run` total time (cold / warm) | 126.84 s cold / 18.09 s warm | `docker build --no-cache -q -t bondforge:1.0.0 . && docker run --rm -v "d:\Yubi\out:/app/out" bondforge:1.0.0 selfcheck` |

### Section 4

| Metric | Value | Command |
|---|---|---|
| Baseline digest D1 (post-Step A) | `0818b5e6a89cdd7f8b3bdb855afa27625b9330108aa2fedfeed8863104c69b48` (47,038 / 1,980 / 982) | `docker run --rm -v "d:\Yubi\out:/app/out" bondforge:1.0.0 selfcheck` |
| Baseline digest D2 (post-Step B & D) | `7ce7ebfabc704178baac9cae70721e77f39dd3f9b301721e090f53a0279c07ea` (1T == 8T) | `docker run --rm -v "d:\Yubi\out:/app/out" bondforge:1.0.0 selfcheck` |
| Baseline digest D3 (superseded by D4) | `b5de2bfed6507e8b94d1cd6860dd58f13a9d02fbc13d3f30aa97c126d871e4af` (superseded by Section 5 `0.1` first-period definition) | `docker run --rm bondforge:1.0.0 selfcheck` |
| Baseline digest D4 (FINAL, `1T == 8T == 2048 == bind`) | `893b4edfe5ad75c6ac0278c6f94af42c794d5b131c161e97b6d5c5fc6ff55f27` (47,038 / 1,980 / 982; `1T == 8T == chunk 2048 == Windows bind mount`) | `docker run --rm bondforge:1.0.0 selfcheck` & `batch` parity script |
| Golden cases / pass rate (FINAL) | 320/320 accrued (`4.938e-13 <= 1e-8`); **317/320** strict (`1e-8` price, `1e-9` ytm_dec, `1e-5` risk; all 8 `30/360 US` cases now pass!); 3/320 proven Category-3 `ZERO \| ACT/ACT ICMA` exemptions (`GLD-0029,0119,0269`, proof in `scripts/prove_zero_icma.py` & `data/golden/zero_icma_proof.txt`) | `docker run --rm bondforge:1.0.0 verify --golden data/golden/golden_prices.csv` |
| Golden max deviations (all 320 / non-exempt 317) | All 320: clean/dirty `9.132e-04`, accrued `4.938e-13`, ytm_dec `5.311e-06`, mod_dur `1.542e-04`, conv `2.551e-04`. Non-exempt 317: all within `1e-8`/`1e-9`/`1e-5` | `docker run --rm bondforge:1.0.0 verify --golden data/golden/golden_prices.csv` |
| Adversarial & total tests (FINAL) | 31 adversarial tests + 20 validation tests + 1 golden test (`183 / 183 / 0` total) | `docker build --target test-builder -t bondforge-test:1.0.0 . && docker run --rm bondforge-test:1.0.0 mvn test` |
| Cold build & warm `selfcheck` times (FINAL) | Pre-0.6: `124.65 s` cold / `10.46 s` warm (user: `101.4 s` / `11.4 s`). Post-0.6 lean `Dockerfile`: **`46.50 s` cold** (`-62.7%`) / **`10.46 s` warm** | `docker build --no-cache -t bondforge:1.0.0 .` & `docker run --rm bondforge:1.0.0` |
| Latency p50 / p95 / p99 (µs, warm, FINAL) | schedule: `1.291 / 2.852 / 5.562` \| price: `2.277 / 3.655 / 5.642` \| ytm: `10.889 / 15.800 / 28.694` | `docker run --rm bondforge:1.0.0 bench all` |
| Throughput vs threads (50k `/tmp`, FINAL) | Warm (`bench all`): 1T `8,569/s` (`5835.0 ms`) \| 2T `17,534/s` (`2851.6 ms`) \| 4T `29,215/s` (`1711.5 ms`) \| 8T `40,782/s` (`1226.0 ms`, **4.76x**; `-5.2%` vs pre-0.1 `43,026/s`). Cold single-JVM (`batch`): 1T `8,335/s` (`5998.6 ms`), 8T `/tmp` `14,209/s` (`3519.0 ms`), 8T `chunk 2048` `15,762/s` (`3172.2 ms`), 8T bind mount `11,231/s` (`4452.1 ms`). (`selfcheck` 8T: `3215.9 ms` / `15,548/s` because JVM is partially warmed by sample run) | `bench all`, `selfcheck`, `batch` |
| `StrictMath` vs `Math` (8T, 50k kernel) | `StrictMath`: `165.06 ms` (`302,919 rows/s`) vs `Math`: `23.05 ms` (`2,169,057 rows/s`) -> `+616.05%` kernel overhead (~`142 ms` / ~4.6% of 3.08 s 50k end-to-end batch) | `StrictMathBench.java` in `bondforge-test:1.0.0` |
| 100k vs 1M scaling + stage breakdown + peak heap (FINAL) | 100k: `2,537.5 ms` (`39,408/s`, `heap 1170.5 MB`) \| 1M: `23,203.2 ms` (`43,098/s`, parse `3213.9`, val `1869.4`, price `16824.3`, write `1108.5 ms`, `heap 1553.8 MB`). Note: `validate+price+format` is fused in `BatchRunner`, attributed `10%` validate / `90%` price (`write` = `ResultWriter` + SHA-256 digest) | `docker run --rm bondforge:1.0.0 bench all` & `BatchRunner.java` |
| 50k stress rejection histogram (982 rejected rows, 1,087 error codes) | `SETTLEMENT_NOT_BEFORE_MATURITY`: 192, `MATURITY_NOT_AFTER_ISSUE`: 105, `UNKNOWN_CALENDAR`: 100, `YIELD_OUT_OF_DOMAIN`: 99, `NON_POSITIVE_FACE`: 95, `NEGATIVE_COUPON`: 89, `INVALID_PRICE`: 87, `CURVE_DATE_MISMATCH`: 86, `SETTLEMENT_BEFORE_ISSUE`: 81, `UNSUPPORTED_FREQUENCY`: 80, `UNSUPPORTED_DAY_COUNT`: 73 | `/tmp/out_8t/batch_summary.txt` |
| Corrupted input CLI demo (FINAL) | Truncated CSV -> `File Error [MISSING_REQUIRED_COLUMNS]: Missing required column(s): maturity_date` (exit 3); binary garbage -> `File Error [UNREADABLE_OR_INVALID_ENCODING]: Input file is not valid UTF-8 (Input length = 1). Suggestion: Re-save the CSV as UTF-8.` (exit 3), zero stack traces | `bondforge:1.0.0 batch` on `/tmp/truncated.csv` & `/tmp/garbage.bin` |
| BigDecimal path vs fast path speedup (FINAL) | `108.4x` (`5.16 ms` vs `559.52 ms` over 250 cases, max err `1.705e-12`) | `docker run --rm bondforge-test:1.0.0 mvn -Dtest=PricingAndRiskTest test` |
| Cache on vs off | No schedule cache added (pure schedule gen is `1.39 µs` p50) | `docker run --rm bondforge:1.0.0 bench all` |
| Bottleneck at 10x + remediation | `price` stage is `71.9%` (`15.8 s` at 1M) due to per-row schedule + 4 shock reprices; `parse` is `13.9%` (`HashMap` per row). Peak heap grew `1185 MB -> 1514 MB` (100k -> 1M) from `RawRow`/`RowResult` chunk arrays. Remediate via array-backed rows, reusable shock buffers, and optional schedule cache | `docker run --rm bondforge:1.0.0 bench all` |

### Section 5

| Metric | Value | Command |
|---|---|---|
| Fresh-clone cold `make run` time | `57.21 s` total (`44.92 s` cold `docker build --no-cache` + `12.30 s` `selfcheck`, `D4 = 893b4edfe5ad75c6...`, `SELFCHECK PASS`) | `git clone` -> `docker build --no-cache` + `docker run --rm bondforge-fresh:1.0.0` |
| `make test` result | `183 / 183 / 0` (`Failures: 0, Errors: 0, Skipped: 0`) | `docker build --target test-builder -t bondforge-test:1.0.0 . && docker run --rm bondforge-test:1.0.0 mvn test` |
| SUBMISSION.md word count | `791` words (`<= 800` limit) | `wc -w SUBMISSION.md` |
| Time ledger (per section vs box) | S1: ~14m / 25m \| S2: ~12m / 25m \| S3: ~12m / 25m \| S4+addendum: ~42m / 55m \| S5: ~10m / 40m | B7 timestamps |

### Section 6 (Optional UI branch `ui`, `final-submission` untouched)

| Metric | Value | Command |
|---|---|---|
| Tests (total / passed / failed) | `196 / 196 / 0` (13 new `ApiServerTest` + 183 earlier) | `docker build --target test-builder -t bondforge-test:1.0.0 . && docker run --rm bondforge-test:1.0.0 mvn test` |
| Cold `docker build --no-cache` before / after | `46.50 s` -> **`43.30 s`** (zero new Maven deps) | `docker build --no-cache -q -t bondforge:1.0.0 .` |
| Digest D4 unchanged proof (`selfcheck`) | `893b4edfe5ad75c6...` (`1T == 8T`, `SELFCHECK PASS`) | `docker run --rm bondforge:1.0.0` |
| API vs CLI equality | `/api/price` par clean `100.0`, mod dur `4.376032`; `/api/batch` `bonds_sample.csv` digest == CLI `BatchRunner` digest | `mvn -Dtest=ApiServerTest test` |
| `POST /api/price` latency (200 local reqs) | median `44.515 ms`, p95 `48.264 ms` | `mvn -Dtest=ApiServerTest test` |

## B6. Open questions

| ID | Question | Owner | Status |
|---|---|---|---|
| Q-001 | Which "price elasticity of demand" is intended: price-yield sensitivity, or demand response to price? (Ask the campus coordinator) | User | Open |
| Q-002 | What exact format will the evaluator's sample data use? (Aliases and mapping cover it for now) | User | Open |
| Q-003 | Does the evaluation machine have `make`, or only Docker? (Both commands are provided) | User | Open |

## B7. Section sign-off record

| Section | Agent finished at | User approved at | Notes |
|---|---|---|---|
| 1 | 2026-12-06 12:01 IST | | 46/46 tests pass, Docker pipeline green |
| 2 | 2026-12-06 12:13 IST | | 119/119 tests pass (73 new), cold build 90.40 s |
| 3 | 2026-12-06 12:25 IST | | 150/150 tests pass (31 new), cold build+selfcheck 126.84 s, Cut List #1 applied |
| 4 | 2026-12-06 13:07 IST | 2026-12-06 13:13 IST | 180/180 tests pass, unified production pricer (`D3`), `GLD-0135` & `Thirty360.USA` fixed, 309/320 strict + 11 proven Cat-3 exemptions, 4.43x 8T speedup |
| 5 | 2026-12-06 13:23 IST | 2026-12-06 13:30 IST | 183/183 tests pass, `317/320` strict + 3 `ZERO_ICMA` exemptions (`D4`), lean cold build `46.50 s`, fresh-clone `57.21 s`, `SUBMISSION.md` `791` words, `DEFENSE.md` complete |
| 6 | 2026-12-06 13:36 IST | | Optional `ui` branch: `com.sun.net.httpserver` API + SPA, 196/196 tests pass, `D4` unchanged, cold build `43.30 s`, `final-submission` untouched |

## B8. Defense Prep Sheet (filled in Section 5)

See [DEFENSE.md](DEFENSE.md) for the complete live defense study sheet (14 Q&As, 9 modified-constraint drills, numbers by heart, and real-bug summaries).
