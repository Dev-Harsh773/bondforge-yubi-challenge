# BondForge — High-Precision Bond Pricing Engine

Deterministic, cash-flow-centric fixed-income pricing, YTM, risk, curve, and batch engine in pure Java 21.

## Prerequisites
- **Docker** (required). `make` is optional; Windows PowerShell equivalents are listed below.
- No local JDK 21, Maven, or Python/QuantLib installation is needed.

## Quick Start

| Goal | `make` | Windows PowerShell (Docker) |
|---|---|---|
| Build & run end-to-end `selfcheck` | `make run` | `docker build -t bondforge:1.0.0 .; docker run --rm -v "${PWD}/out:/app/out" bondforge:1.0.0` |
| Run full test suite (183 tests) | `make test` | `docker build --target test-builder -t bondforge-test:1.0.0 .; docker run --rm bondforge-test:1.0.0 mvn -q test` |
| Run latency & scaling benchmarks | `make bench` | `docker run --rm bondforge:1.0.0 bench all` |
| Regenerate QuantLib 1.36 golden CSV | `make golden` | `docker build -f scripts/Dockerfile.golden -t bondforge-golden:1.0.0 .; docker run --rm -v "${PWD}/data:/app/data" bondforge-golden:1.0.0` |

### What `make run` (`selfcheck`) does
1. Prices the bundled sample dataset (`data/sample/bonds_sample.csv` + `curve_sample.csv`).
2. Generates a 50,000-row seeded stress file (`seed=42`, 2% invalid rate) and runs it with 8 threads and 1 thread, verifying identical SHA-256 result digests (`893b4edfe5ad75c6...`).
3. Verifies 320 QuantLib 1.36 golden cases (`317/320` strict `1e-8` price / `1e-9` YTM / `1e-5` risk; `3/320` proven `ZERO | ACT/ACT ICMA` exemptions).
4. Prints `SELFCHECK PASS` and exits `0` automatically.

### Run the UI
```powershell
docker run --rm -p 8080:8080 bondforge:1.0.0 serve --port 8080
```
Then open `http://localhost:8080` in your browser (tabs: **Price a bond**, **Batch file**, **About**; works offline with zero external dependencies).

## CLI Reference
Run via `docker run --rm bondforge:1.0.0 <command> [flags]`:
- `selfcheck`: End-to-end sample, 50k determinism, and QuantLib golden verification.
- `schedule`: Generate cash-flow schedule (`--issue`, `--maturity`, `--freq`, `--dc`, `--bdc`, `--cal`, `--eom`, `--first-coupon`, `--coupon`, `--face`).
- `price`: Price single bond from yield, curve, or clean price (`--settle`, `--yield` | `--curve` | `--clean-price`, `--shift-bp`, `--spread-bps`).
- `batch`: Process CSV (`--bonds`, `--out`, optional `--curve`, `--mapping`, `--rate-unit percent|decimal`, `--threads`, `--chunk-size`, `--shift-bp`).
- `gen-data`: Generate synthetic CSV (`--rows`, `--seed`, `--invalid-rate`, `--out`).
- `verify`: Run QuantLib golden check (`--golden data/golden/golden_prices.csv`).
- `elasticity`: Compute price-yield elasticity and demand arc/log-log elasticity.
- `bench`: Run `schedule`, `price`, `ytm`, or `all` benchmarks.

## Pricing Formula (Sequential Day-Count Compounding)
For `n` cash flows with `paymentDate > settlementDate` (`f = 1` for `ZERO` by default, `1 + y/f > 0`):
```text
dt_1  = DCF(periodStart_1, payment_1) - DCF(periodStart_1, settle)   (coupon bond, settle > periodStart_1)
      = DCF(settle, payment_1)                                       (otherwise / ZERO)
dt_k  = DCF(payment_{k-1}, payment_k)                                (k = 2..n)
tau_k = sum_{j=1..k} f * dt_j
Dirty = sum_{k=1..n} CF_k / (1 + y/f)^tau_k
Accrued = face * couponRate * DCF(periodStart_1, settle)
Clean = Dirty - Accrued
```
- **Rounding policy**: All intermediate arithmetic uses IEEE-754 `double` with `StrictMath`; rounding (`BigDecimal HALF_EVEN`, 8 dp for prices/accrued/risk, 6 dp for yield %, 2 dp for currency totals) happens only at CSV/JSON output.
- **Elasticity**: Both **price-yield elasticity** (`(dClean/Clean)/(dy/y)`, undefined at `y = 0` with warning) and **demand elasticity** (arc midpoint + log-log) are implemented.

## Input Schema, Aliases, Outputs & Extensions
- **Columns**: `bond_id`, `isin`(opt), `face_value`, `coupon_rate_pct`, `issue_date`, `maturity_date`, `first_coupon_date`(opt), `settlement_date` or `trade_date`+`settlement_lag`, `frequency`, `day_count`, `business_day_convention`, `calendar`, `eom`, `pricing_mode` (`YIELD|CURVE|PRICE_TO_YIELD`), `market_yield_pct`, `clean_price`, `spread_bps`(opt).
- **Aliases & defaults**: Configured in `config/column_aliases.properties` (case-insensitive, ignoring `_`, `-`, spaces) and `config/validation.properties` (`curve_max_age_days=10`).
- **Outputs**: `priced_bonds.csv`, `warnings.csv`, `rejected_records.csv`, `batch_summary.txt`, `batch_summary.json`, `results_digest.txt` (timestamp-free SHA-256), `manifest.json`.
- **Conventions & extending**:
  - Frequencies: `ANNUAL`, `SEMI_ANNUAL`, `QUARTERLY`, `MONTHLY`, `ZERO`.
  - Day counts: `30/360 US`, `30E/360`, `ACT/360`, `ACT/365F`, `ACT/ACT ISDA`, `ACT/ACT ICMA`.
  - BDC: `UNADJUSTED`, `FOLLOWING`, `MODIFIED_FOLLOWING`, `PRECEDING`; Calendars: `WEEKENDS`, `TARGET` (`data/calendars/TARGET.csv`).
  - **To add a convention**: implement `DayCount` and register in `DayCountRegistry.java` (1 line), add an enum constant in `Frequency.java`, or drop a `NAME.csv` holiday file into `data/calendars/`.

## Architecture & Repo Layout
```text
core (pure Java: convention, schedule, curve, pricing, solver, risk, elasticity)
  ^-- validation (config-driven rules, ISIN, error/warning codes)
  ^-- batch (streaming chunked parallel Runner + SHA-256 Digest + Manifest)
  ^-- cli / selfcheck / audit (zero Spring, zero DB)
```
- **Known limitations**: Fixed-rate bullet and zero-coupon bonds only (no callable, floating, amortising, or ex-coupon); no Spring Boot REST/UI (intentionally cut to keep cold Docker build at `46.50 s`).
- **Layout**: `Dockerfile`, `Makefile`, `pom.xml`, `config/`, `data/` (`calendars/`, `golden/`, `sample/`), `scripts/` (`Dockerfile.golden`, `gen_golden.py`, `prove_zero_icma.py`), `src/main/java/com/bondforge/`, `tests/java/com/bondforge/`.
