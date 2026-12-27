"""python scripts/test_valuation.py — checks the valuation maths on made-up data (no network)."""
import math
import valuation as va

NOW = 1.79e9
WK = 7 * 86400
px = [(NOW - WK * (520 - i), 100.0) for i in range(521)]
q = [(NOW - 91 * 86400 * i - 5 * 86400, 1.25) for i in range(59)][::-1]
half = [(NOW - 182 * 86400 * i - 5 * 86400, 2.5) for i in range(30)][::-1]


def near(a, b, tol=0.6):
    assert a is not None and abs(a - b) <= tol, (a, b)


assert va.reports_per_year(q) == 4 and va.reports_per_year(half) == 2
for e in (q, half):  # both earn 5 a year, so both sit on P/E 20
    s = va.ey_series(px, e)
    near(1 / max(s.items())[1][1], 20, 0.01)
hold = [{"weight": 0.1, "ey": va.ey_series(px, q)} for _ in range(8)]
hist, cur, cover, n = va.fund_pe(hold, "ey")
near(cur, 20, 0.01); near(cover, 0.8, 0.001); assert n == 8
near(va.own_score(hist, 20, NOW)[0], 50)                      # usual level = 50
near(va.own_score(hist, 20 * math.exp(-0.16), NOW)[0], 100)   # two (floored) deviations cheap = 100
near(va.own_score(hist, 20 * math.exp(0.16), NOW)[0], 0)
near(va.own_score(hist, 20 * math.exp(0.08), NOW, high_is_cheap=True)[0], 75)
assert va.own_score(hist[-20:], 20, NOW) == (None, None)      # under three years: no score
wide = [(t, 20 * math.exp(0.3 * math.sin(i))) for i, (t, _) in enumerate(hist)]
assert va.own_score(wide, 17, NOW)[0] < va.own_score(hist, 17, NOW)[0]  # swingy groups get a wider band
divs = [(NOW - 91.3 * 86400 * i - 86400 * (i % 3) * 4, 1.0) for i in range(60)][::-1]
ys = va.yield_series(px, divs); assert all(abs(v - 0.04) < 1e-9 for _, v in ys[2:]), "shifting pay dates"
assert va.usable_yield(ys, NOW) is not None
assert va.usable_yield(va.yield_series(px, divs + [(NOW - 86400, 12.0)]), NOW) is None  # one-off payout
two = [(NOW - 182.6 * 86400 * i - 86400 * (i % 2) * 9, 1.5) for i in range(30)][::-1]
two = sorted(two + [(t + 14 * 86400, 0.01) for t, _ in two[1::2]])  # half-yearly payer with tiny extras
near(100 * va.usable_yield(va.yield_series(px, two), NOW), 3.0, 0.05)
assert va.whole_fund({"pe": 3.9, "pb": 0.59, "pcf": 0.23})[0] is None   # Brazil's broken row
near(va.whole_fund({"pe": 0.04, "pb": 0.1, "pcf": 0.05})[0], 25, 0.01)
v, parts = va.fund_valuation(va.INTL, hold[:1], px, [], [], NOW); assert v is None  # one stock is not enough
v, parts = va.fund_valuation(va.YIELD, hold, px, divs, [(t, 4.0) for t, _ in px], NOW); near(v, 50); assert len(parts) == 3
loss = [{"weight": 0.1, "ey": va.ey_series(px, [(t, -1.0) for t, _ in q])}] + hold
assert va.fund_pe(loss, "ey")[1] > 20                         # a loss-making holding makes the fund dearer
base = [(i, 1.0, 1.0) for i in range(12)]
assert va.clean_eps(base + [(12, -20.0, 0.9)])[-1][1] == 0.9    # write-down left out
assert va.clean_eps(base + [(12, 9.0, 8.0)])[-1][1] == 9.0      # a boom analysts expected is kept
assert va.clean_eps(base + [(12, 0.5, 0.1)])[-1][1] == 0.5      # ordinary surprise is kept
assert va.clean_eps(base + [(12, 7.0, None)])[-1][1] == 7.0
print("all valuation tests passed")
