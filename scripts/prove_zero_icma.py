import csv
import math
import QuantLib as ql

def parse_date(s):
    y, m, d = map(int, s.split('-'))
    return ql.Date(d, m, y)

CAL_MAP = {"WEEKENDS": ql.WeekendsOnly(), "TARGET": ql.TARGET()}
BDC_MAP = {
    "UNADJUSTED": ql.Unadjusted,
    "FOLLOWING": ql.Following,
    "MODIFIED_FOLLOWING": ql.ModifiedFollowing,
    "PRECEDING": ql.Preceding,
}

with open("/app/data/golden/golden_prices.csv", newline="") as f:
    for row in csv.DictReader(f):
        if row["bond_id"] not in {"GLD-0029", "GLD-0119", "GLD-0269"}:
            continue
        bid = row["bond_id"]
        issue = parse_date(row["issue_date"])
        mat = parse_date(row["maturity_date"])
        settle = parse_date(row["settlement_date"])
        cal = CAL_MAP[row["calendar"]]
        bdc = BDC_MAP[row["business_day_convention"]]
        y = float(row["market_yield_pct"]) / 100.0
        dc = ql.ActualActual(ql.ActualActual.ISMA)

        zcb = ql.ZeroCouponBond(0, cal, 100.0, mat, bdc)
        zcb_clean = zcb.cleanPrice(y, dc, ql.Compounded, ql.Annual, settle)

        mat_adj = cal.adjust(mat, bdc)
        t_forward_1y = dc.yearFraction(settle, mat_adj, settle, settle + ql.Period(1, ql.Years))
        p_forward_1y = 100.0 / ((1.0 + y) ** t_forward_1y)
        t_zcb = -math.log(zcb_clean / 100.0) / math.log(1.0 + y) if y != 0 else 0.0

        print(f"{bid}: settle={settle.ISO()} mat_adj={mat_adj.ISO()} y={y:.6f} | "
              f"ql_ZCB_clean={zcb_clean:.10f} (t={t_zcb:.10f}) | "
              f"1Y_ref_clean={p_forward_1y:.10f} (t={t_forward_1y:.10f}) | "
              f"diff={abs(zcb_clean - p_forward_1y):.3e}")
