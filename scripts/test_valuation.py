"""python scripts/test_valuation.py — checks the valuation maths on made-up data (no network)."""
import sys
import math
import quality as qa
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
v, parts, _ = va.fund_valuation(va.INTL, hold[:1], px, [], [], NOW); assert v is None  # one stock is not enough
v, parts, _ = va.fund_valuation(va.YIELD, hold, px, divs, [(t, 4.0) for t, _ in px], NOW); near(v, 50); assert len(parts) == 3
loss = [{"weight": 0.1, "ey": va.ey_series(px, [(t, -1.0) for t, _ in q])}] + hold
assert va.fund_pe(loss, "ey")[1] > 20                         # a loss-making holding makes the fund dearer
base = [(i, 1.0, 1.0) for i in range(12)]
assert va.clean_eps(base + [(12, -20.0, 0.9)])[-1][1] == 0.9    # write-down left out
assert va.clean_eps(base + [(12, 9.0, 8.0)])[-1][1] == 9.0      # a boom analysts expected is kept
assert va.clean_eps(base + [(12, 0.5, 0.1)])[-1][1] == 0.5      # ordinary surprise is kept
assert va.clean_eps(base + [(12, 7.0, None)])[-1][1] == 7.0
assert va.steady_eps(10, 2) == 4 and va.steady_eps(3, 2) == 3 and va.steady_eps(-1, 2) == -1
assert va.steady_eps(10, -5) == 3.0 and va.steady_eps(10, None) == 10
# Eight steady companies plus a chip maker whose profit just rose tenfold: plain P/E says cheap, the capped one must say less.
boom = [(t, e * (10 if i >= 55 else 1)) for i, (t, e) in enumerate(q)]
grow = [(t, 1.3 ** (i / 4)) for i, (t, _) in enumerate(q)]
assert va.ey_series(px, grow, steady=True) == va.ey_series(px, grow)  # 30% a year is not a boom
wob = [(t, p * math.exp(0.25 * math.sin(i / 20))) for i, (t, p) in enumerate(px)]
wob[-1] = (NOW, 100.0)
jump = [(t, p * (5 if t > boom[55][0] else 1)) for t, p in wob]  # its price rose fivefold: half the plain P/E, yet dear on normal profits
chip = {"weight": 0.4, "ey": va.ey_series(jump, boom, steady=True), "eyraw": va.ey_series(jump, boom), "fey": va.forward_ey(jump, boom, 5)}
rest = [{"weight": 0.1, "ey": va.ey_series(wob, q, steady=True), "eyraw": va.ey_series(wob, q), "fey": va.forward_ey(wob, q, 16)} for _ in range(8)]
v, parts, warn = va.fund_valuation(va.FORWARD, rest + [chip], wob, [], [], NOW)
assert warn and parts[2]["weight"] == 0.1 and parts[-1]["weight"] == 0.0 and parts[-1]["score"] > parts[0]["score"]
v, parts, warn = va.fund_valuation(va.FORWARD, rest, wob, [], [], NOW)
assert warn is None and parts[1]["weight"] == 0.4
# Quality: steady growth beats one spectacular year
flat4, rev4 = [10, 11, 12, 13], [100, 104, 108, 112]
steady = qa.quality([1, 1.12, 1.25, 1.4, 1.57, 1.76, 1.97, 2.2, 2.46], flat4, rev4, 0.12, 0.2, 0.5)
spike = qa.quality([1, 0.9, 1.0, 0.8, 0.9, 1.0, 0.9, 1.0, 3.0], [9, 10, 9, 30], rev4, 0.27, 0.4, 0.5)
assert steady[0] > spike[0] + 25, (steady, spike)
young = qa.quality([0.1, 0.5, 2.0], [1, 5, 20], [50, 60, 80], 0.25, 0.4, 1.0)
assert young[0] <= 50 and "ประวัติสั้น" in young[3]
assert qa.quality([], [], [], 0.2, 0.2, 1.0)[0] is None
near(qa.quality([1, 2, 1.98, 3, 4, 5, 6, 7, 8], flat4, rev4, 0.1, 0.1, 1)[2], 1.0, 0.001)  # a 1% dip counts as steady
assert qa.debt("Banks - Regional", 5.0, 1, 1, None, 0.08)[:2] == ("ทุน/สินทรัพย์", "8.0%")
assert qa.debt("Restaurants", None, 50, 2, 16, None)[1] == "3.0 เท่า"       # negative book equity
assert qa.debt("Travel Services", None, 5, 9, 16, None)[2] == 1.0
assert qa.debt("Software", 0.5, 5, 9, 16, None)[0] == "หนี้/ทุน"
lose = va.ey_series(px, q[:-4] + [(t, -0.5) for t, _ in q[-4:]], steady=True)
assert va.losing_money({"ey": lose, "margin": 0.1}, None) and va.losing_money({"ey": {}, "margin": -0.1}, None)
assert not va.losing_money({"ey": va.ey_series(px, q), "margin": -0.1}, 50)  # a write-down, but normal profit is fine
assert not va.losing_money({"ey": {}, "margin": None}, None)
tiny = va.ey_series(px, [(t, 0.01) for t, _ in q], steady=True)
assert va.losing_money({"ey": tiny, "margin": -0.04}, None) and not va.losing_money({"ey": tiny, "margin": 0.04}, None)
one = {"ey": va.ey_series(wob, q, steady=True)}
own = va.stock_valuation(one, None, NOW)
near(va.stock_valuation(one, 10, NOW), 0.7 * own, 0.01)          # twice its industry's P/E: no peer points
near(va.stock_valuation(one, 40, NOW), 0.7 * own + 30, 0.01)     # half its industry's P/E: all of them
assert va.stock_valuation({"ey": va.ey_series(px[-60:], q)}, 40, NOW) is None  # peers alone never make a label
# Bonds: the yield left after slow-moving inflation
flat = va.inflation_trend({(y, m): 100 * 1.02 ** (y - 1990 + m / 12) for y in range(1990, 2021) for m in range(1, 13)})
near(flat(2021, 1), 2.0, 0.001)
assert flat(1992, 1) is None  # too little history
jump = va.inflation_trend({(y, m): 100 * 1.02 ** (y - 1990 + m / 12) * (1.05 if y == 2020 else 1) for y in range(1990, 2021) for m in range(1, 13)})
assert 2.3 < jump(2021, 1) < 3.2, jump(2021, 1)  # one bad year moves it a little, not by 5 points
assert va.extra_yield_score([(i, i) for i in range(40)]) == 100 * 39 / 40 and va.extra_yield_score([(i, -i) for i in range(40)]) == 0
assert va.extra_yield_score([]) is None
# US stocks: this year's and 5-year average profits count the same
both = {"ey": va.ey_series(wob, q, steady=True), "ey5": va.ey_series(wob, q, 5)}
assert va.stock_valuation(both, None, NOW) == own  # abroad only this year's
assert va.stock_valuation(both, 40, NOW) is not None
assert va.stock_valuation(one, None, NOW + 200 * 86400) is None  # reports stopped half a year ago
# Currencies: pence against pounds, and profits that already fit stay untouched
last4 = sum(e for _, e in q[-4:])
fair = px[-1][1] / last4
pounds = [(t, e / 100) for t, e in q]
near(va.match_currency(px, pounds, [(True, lambda t: 100.0)], fair)[-1][1], q[-1][1], 1e-9)
half = [(t, e if i < len(q) - 12 else e / 100) for i, (t, e) in enumerate(q)]  # older reports already in the right currency
assert all(abs(a[1] - b[1]) < 1e-9 for a, b in zip(va.match_currency(px, half, [(True, lambda t: 100.0)], fair), q))
assert va.match_currency(px, q, [(True, lambda t: 100.0)], fair) is q
assert va.match_currency(px, q, [(True, lambda t: 1.1)], fair * 4) is q  # a one-off profit, not a currency
# Growth out of a loss is not a percentage
assert qa.steady_growth([-3, -2, -1, 1, 2]) is None
assert qa.quality([-3, -2, -1, -0.5, 1, 2, 2.5], [1, 2, 3], [9, 9, 9], 0.1, 0.1, 1)[1] is None
# Company holdings lists: 15 largest, and only when the list is recent and is the same fund
import types
from datetime import date
sys.modules.setdefault("yfinance", types.ModuleType("yfinance"))
import fund_scan as fs
day = date(2026, 12, 28)
rows = [("A" + chr(65 + i), "n", 0.06 - i / 1000) for i in range(20)] + [("BRK.B", "b", 0.2), ("-", "cash", 0.3), (None, "x", 0.1), ("CASH_USD", "c", 0.1)]
got = fs.clean_holdings(rows, day, ["BRK-B", "AA", "AB"], day)
assert len(got) == 15 and got[0][0] == "BRK-B" and got[1][0] == "AA"
assert fs.clean_holdings(rows, date(2026, 10, 1), [], day) is None      # old
assert fs.clean_holdings(rows[:9], day, [], day) is None                 # incomplete
assert fs.clean_holdings(rows, day, ["X", "Y", "AA"], day) is None       # another fund
assert len(fs.SET50_STOCKS) == len(set(fs.SET50_STOCKS)) == 15
# DCA zone: a weekly candle on the EMA200 this week or last, price still near the line
flat_w = [(101, 99, 100)] * 250
assert fs.dca_zone(flat_w)
assert not fs.dca_zone(flat_w[:150])                                          # line does not exist yet
assert fs.dca_zone(flat_w + [(104, 101.5, 103)])                              # touched last week, still near
assert not fs.dca_zone(flat_w + [(104, 101.5, 103)] * 2)                      # two weeks clear of it
assert not fs.dca_zone(flat_w + [(110, 99, 109)])                             # touched, but already 9% away
assert not fs.dca_zone(flat_w + [(100, 85, 86)])                              # fell through it
# Dividends of the latest 12 months: a date that moves a few days must not add or lose a payment
D = 86400
q4 = [(1000 * D - k * 91 * D, 1.0) for k in range(7)][::-1]
assert fs.paid_yield(q4, 100, 1001 * D) == fs.paid_yield(q4, 100, 1085 * D) == 0.04
assert fs.paid_yield([(1000 * D - 364 * D, 1.0)] + q4[-4:], 100, 1000.5 * D) == 0.04
assert fs.paid_yield([(700 * D, 3.0)], 100, 1000 * D) == 0.03                # once a year
assert fs.paid_yield([(500 * D, 3.0)], 100, 1000 * D) == 0.0                 # stopped paying
assert fs.paid_yield([], 100, 1000 * D) == 0.0 and fs.paid_yield([], None, 0) is None
# Real payment lists of December 2026
import calendar
pay = lambda *x: [(calendar.timegm(time.strptime(d, "%y-%m-%d")), v) for d, v in x]
import time
n30 = pay(("26-12-30", 0))[0][0]
icbc = pay(("25-07-03", .18), ("25-12-04", .156), ("26-05-04", .194), ("26-10-09", .177))
assert abs(sum(fs.last_year(icbc, n30)) - .371) < 1e-9 and not fs.one_off(icbc, n30)
ewy, ewt = pay(("25-12-16", 2.037), ("26-12-15", 16.082)), pay(("25-12-16", 2.816), ("26-12-15", 7.452))
ais = pay(("25-02-20", 5.74), ("25-08-19", 6.89), ("26-02-27", 27.41), ("26-08-19", 8.69))
assert fs.one_off(ewy, n30) and fs.one_off(ewt, n30) and fs.one_off(ais, n30)
ktb = pay(("25-04-16", 1.545), ("25-11-11", .43), ("26-04-10", 2.24), ("26-09-22", .48))
raised = pay(("25-03-12", .01), ("25-06-11", .01), ("25-09-11", .01), ("25-12-04", .01), ("26-03-11", .01), ("26-06-10", .25), ("26-09-10", .25), ("26-12-04", .25))
assert not fs.one_off(raised, n30)
assert not fs.one_off(ktb, n30) and not fs.one_off(q4, 1001 * D) and not fs.one_off([], n30)
# Stages: rising, falling, and too short
import stage as stg
wk = lambda f, n=400: [(f(i) * 1.02, f(i) * 0.98, f(i)) for i in range(n)]
assert stg.stage(wk(lambda i: 100 * 1.004 ** i)) == 2 and stg.stage(wk(lambda i: 100 * 0.996 ** i)) == 4
assert stg.stage(wk(lambda i: 100.0, 150)) == 0
assert stg.stage(wk(lambda i: 100 * 1.006 ** min(i, 600 - i), 460)) == 4      # up 300 weeks, then down
print("all valuation tests passed")
