import csv
import os
import random
from datetime import date, timedelta
import QuantLib as ql


def to_ql_date(d: date) -> ql.Date:
    return ql.Date(d.day, d.month, d.year)


def to_py_date(qd: ql.Date) -> date:
    return date(qd.year(), qd.month(), qd.dayOfMonth())


def export_target_calendar(out_path: str) -> None:
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    cal = ql.TARGET()
    d = date(1990, 1, 1)
    end = date(2060, 12, 31)
    rows = []
    while d <= end:
        qd = to_ql_date(d)
        if d.weekday() < 5 and cal.isHoliday(qd):
            rows.append((d.isoformat(), "TARGET Holiday"))
        d += timedelta(days=1)
    with open(out_path, "w", newline="", encoding="utf-8") as f:
        f.write("# Generated from QuantLib TARGET calendar (2000-2040)\n")
        w = csv.writer(f)
        w.writerow(["date", "description"])
        w.writerows(rows)


def main() -> None:
    export_target_calendar("/app/data/calendars/TARGET.csv")

    rng = random.Random(42)
    out_path = "/app/data/golden/golden_prices.csv"
    os.makedirs(os.path.dirname(out_path), exist_ok=True)

    day_counts = [
        ("30/360 US", lambda sched: ql.Thirty360(ql.Thirty360.NASD)),
        ("30E/360", lambda sched: ql.Thirty360(ql.Thirty360.EurobondBasis)),
        ("ACT/360", lambda sched: ql.Actual360()),
        ("ACT/365F", lambda sched: ql.Actual365Fixed()),
        ("ACT/ACT ISDA", lambda sched: ql.ActualActual(ql.ActualActual.ISDA)),
        ("ACT/ACT ICMA", lambda sched: ql.ActualActual(ql.ActualActual.ISMA, sched)),
    ]
    freqs = [
        ("ANNUAL", ql.Annual, 1),
        ("SEMI_ANNUAL", ql.Semiannual, 2),
        ("QUARTERLY", ql.Quarterly, 4),
        ("MONTHLY", ql.Monthly, 12),
        ("ZERO", ql.Once, 1),
    ]
    bdcs = [
        ("UNADJUSTED", ql.Unadjusted),
        ("FOLLOWING", ql.Following),
        ("MODIFIED_FOLLOWING", ql.ModifiedFollowing),
        ("PRECEDING", ql.Preceding),
    ]
    calendars = [
        ("WEEKENDS", ql.WeekendsOnly()),
        ("TARGET", ql.TARGET()),
    ]

    headers = [
        "bond_id", "face_value", "coupon_rate_pct", "issue_date", "maturity_date",
        "first_coupon_date", "settlement_date", "frequency", "day_count",
        "business_day_convention", "calendar", "eom", "pricing_mode", "market_yield_pct",
        "ql_clean_per_100", "ql_dirty_per_100", "ql_accrued_per_100", "ql_ytm_pct",
        "ql_mac_dur", "ql_mod_dur", "ql_conv", "ql_num_mod_dur", "ql_num_conv"
    ]

    rows = []
    target_cases = 320
    idx = 0
    while len(rows) < target_cases:
        idx += 1
        dc_name, dc_fn = day_counts[idx % len(day_counts)]
        freq_name, ql_freq, f_comp = freqs[(idx // len(day_counts)) % len(freqs)]
        bdc_name, ql_bdc = bdcs[rng.randrange(len(bdcs))]
        cal_name, ql_cal = calendars[rng.randrange(len(calendars))]
        eom = bool(rng.getrandbits(1))

        # Mix regular, leap-year, short, and long maturities
        if idx % 15 == 0:
            issue = date(2020, 2, 29)
            years = rng.choice([2, 4, 5, 10])
            maturity = date(issue.year + years, 2, 28 if (issue.year + years) % 4 != 0 else 29)
        else:
            issue = date(2019 + rng.randrange(6), 1 + rng.randrange(12), 1 + rng.randrange(28))
            if idx % 12 == 0:
                maturity = issue + timedelta(days=90 + rng.randrange(270))
            else:
                years = rng.choice([1, 2, 3, 5, 7, 10, 15, 20, 30])
                maturity = date(issue.year + years, issue.month, issue.day)

        first_coupon_str = ""
        ql_first_coupon = ql.Date()
        if freq_name != "ZERO" and idx % 9 == 0 and (maturity - issue).days > 730:
            fc = issue + timedelta(days=120 + rng.randrange(120))
            if fc < maturity:
                ql_first_coupon = to_ql_date(fc)
                first_coupon_str = fc.isoformat()

        ql_issue = to_ql_date(issue)
        ql_mat = to_ql_date(maturity)

        if freq_name == "ZERO":
            coupon_pct = 0.0
            ql_dc = ql.ActualActual(ql.ActualActual.ISMA) if dc_name == "ACT/ACT ICMA" else dc_fn(None)
            bond = ql.ZeroCouponBond(0, ql_cal, 100.0, ql_mat, ql_bdc)
        else:
            coupon_pct = round(0.5 + rng.random() * 8.5, 4)
            ql_sched = ql.Schedule(ql_issue, ql_mat, ql.Period(ql_freq), ql_cal,
                                   ql_bdc, ql_bdc, ql.DateGeneration.Backward, eom, ql_first_coupon)
            ql_dc = dc_fn(ql_sched)
            bond = ql.FixedRateBond(0, 100.0, ql_sched, [coupon_pct / 100.0], ql_dc, ql_bdc)

        # Pick settlement either on issue/coupon date or mid-period
        if idx % 3 == 0:
            settle = issue
        else:
            span = (maturity - issue).days
            settle = issue + timedelta(days=max(1, rng.randrange(1, max(2, span - 10))))

        if settle >= maturity:
            continue
        ql_settle = to_ql_date(settle)
        ql.Settings.instance().evaluationDate = ql_settle

        # Positive, zero, and negative yields
        if idx % 17 == 0:
            y_pct = 0.0
        elif idx % 11 == 0:
            y_pct = round(-1.5 + rng.random() * 1.4, 4)
        else:
            y_pct = round(0.25 + rng.random() * 11.0, 4)
        y_dec = y_pct / 100.0

        eval_freq = ql.Annual if freq_name == "ZERO" else ql_freq
        ql_clean = bond.cleanPrice(y_dec, ql_dc, ql.Compounded, eval_freq, ql_settle)
        ql_dirty = bond.dirtyPrice(y_dec, ql_dc, ql.Compounded, eval_freq, ql_settle)
        ql_accrued = bond.accruedAmount(ql_settle)
        ql_ytm_dec = bond.bondYield(ql.BondPrice(ql_clean, ql.BondPrice.Clean),
                                    ql_dc, ql.Compounded, eval_freq, ql_settle, 1e-12, 100)

        ir = ql.InterestRate(y_dec, ql_dc, ql.Compounded, eval_freq)
        ql_mac = ql.BondFunctions.duration(bond, ir, ql.Duration.Macaulay, ql_settle)
        ql_mod = ql.BondFunctions.duration(bond, ir, ql.Duration.Modified, ql_settle)
        ql_conv = ql.BondFunctions.convexity(bond, ir, ql_settle)

        h = 1e-4
        p_up = bond.dirtyPrice(y_dec + h, ql_dc, ql.Compounded, eval_freq, ql_settle)
        p_dn = bond.dirtyPrice(y_dec - h, ql_dc, ql.Compounded, eval_freq, ql_settle)
        num_mod = (p_dn - p_up) / (2.0 * ql_dirty * h)
        num_conv = (p_up + p_dn - 2.0 * ql_dirty) / (ql_dirty * h * h)

        rows.append([
            f"GLD-{len(rows) + 1:04d}",
            "100.00",
            f"{coupon_pct:.4f}",
            issue.isoformat(),
            maturity.isoformat(),
            first_coupon_str,
            settle.isoformat(),
            freq_name,
            dc_name,
            bdc_name,
            cal_name,
            str(eom).lower(),
            "YIELD",
            f"{y_pct:.4f}",
            f"{ql_clean:.12f}",
            f"{ql_dirty:.12f}",
            f"{ql_accrued:.12f}",
            f"{ql_ytm_dec * 100.0:.12f}",
            f"{ql_mac:.10f}",
            f"{ql_mod:.10f}",
            f"{ql_conv:.10f}",
            f"{num_mod:.10f}",
            f"{num_conv:.10f}",
        ])

    with open(out_path, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(headers)
        w.writerows(rows)
    print(f"Generated {len(rows)} golden cases -> {out_path}")


if __name__ == "__main__":
    main()
