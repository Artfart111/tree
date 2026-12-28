"""Cheap / expensive measures for fund_scan.py: every fund is compared with its OWN past, not with other groups.

A measure's score is 50 at its usual level, 100 at two standard deviations cheap and 0 at two dear, using the average
of a 5-year and a 10-year window. So calm groups (staples) get a tight band and swingy ones (energy) a wide band.
"""
import math

YEAR = 365.25 * 86400
CHEAP, DEAR = 60, 40  # label limits on the 0-100 valuation score (same numbers in Funds.kt)
FWD_RATIO = 0.80      # usual forward P/E as a share of trailing P/E (S&P 500 5-year averages: about 20 against 25)

PEAK, PEAK_FWD, PEAK_FLOOR = 2.0, 2.5, 0.3  # see steady_eps
PEAK_NOTE = "P/E ต่ำเพราะกำไรช่วงนี้สูงผิดปกติ ซึ่งอาจเป็นจุดพีค คะแนนนี้หักส่วนที่ผิดปกติออกแล้ว"

FORWARD, NORMAL, YIELD, INTL, INCOME = "forward", "normal", "yield", "intl", "income"
METHOD = {"XLE": NORMAL, "XLB": NORMAL, "XLU": YIELD, "XLRE": YIELD, "VNQ": YIELD}


def clamp01(x):
    return max(0.0, min(1.0, x))


def own_score(series, cur, now, log=True, floor=0.08, high_is_cheap=False):
    """(score, 5-year mean) of cur against its own monthly past [(time, value)], or (None, None) with under 3 years."""
    if cur is None or (log and cur <= 0):
        return None, None
    f = math.log if log else (lambda v: v)
    zs, mean5 = [], None
    for years in (5, 10):
        v = [f(x) for t, x in series if t >= now - years * YEAR and (not log or x > 0)]
        if len(v) < 36:
            continue
        m = sum(v) / len(v)
        sd = max(math.sqrt(sum((x - m) ** 2 for x in v) / len(v)), floor)
        zs.append((f(cur) - m) / sd)
        if years == 5:
            mean5 = math.exp(m) if log else m
    if not zs:
        return None, None
    z = sum(zs) / len(zs)
    return clamp01(0.5 + (z if high_is_cheap else -z) / 4) * 100, mean5


def percentile_score(series, cur):
    """100 = cheaper than its whole past, 0 = dearer than its whole past."""
    v = [x for _, x in series]
    return None if cur is None or len(v) < 36 else 100 * sum(1 for x in v if x > cur) / len(v)


def inflation_trend(prices):
    """{(year, month): CPI} -> function(year, month) giving the slow-moving inflation rate known before that month.

    Yearly inflation of the last 10 years, each month counting 1.3% less than the one after it. Bond yields only pay for
    what is left above this, and that gap told later bond returns apart better than the yield itself.
    """
    at = {y * 12 + m: v for (y, m), v in prices.items()}
    yearly = {k: 100 * (v / at[k - 12] - 1) for k, v in at.items() if k - 12 in at}

    def trend(y, m):
        k = y * 12 + m
        got = [(0.987 ** i, yearly[k - i]) for i in range(1, 121) if k - i in yearly]
        return sum(w * v for w, v in got) / sum(w for w, _ in got) if len(got) >= 60 else None

    return trend


def extra_yield_score(series):
    """100 = the latest extra yield [(time, value)] beats its whole past, 0 = the lowest ever."""
    return percentile_score([(t, -v) for t, v in series], -series[-1][1]) if series else None


def monthly(px):
    """Every fourth weekly close plus the latest."""
    return px[::-1][::4][::-1]


def clean_eps(rows):
    """[(time, reported, estimate)] -> [(time, EPS)]. Yahoo sometimes lists a quarter with one-off gains or write-downs;
    analysts leave those out, so a report far from the estimate AND large for the company is replaced by the estimate."""
    out = []
    for i, (t, rep, est) in enumerate(rows):
        near = sorted(abs(r) for _, r, _ in rows[max(0, i - 8):i + 9])
        usual = near[len(near) // 2]
        gap = abs(rep - est) if est is not None else 0
        out.append((t, est if est is not None and gap > 1.5 * abs(est) and gap > usual else rep))
    return out


def reports_per_year(eps):
    """4 for quarterly reporters, 2 for half-yearly ones (common in Europe, Hong Kong and Australia), 1 for yearly."""
    gaps = sorted(b[0] - a[0] for a, b in zip(eps[-13:], eps[-12:]))
    if not gaps:
        return None
    g = gaps[len(gaps) // 2] / 86400
    return 4 if g < 135 else 2 if g < 270 else 1


def eps_at(eps, t, n, years=1):
    """Yearly EPS known at time t; with years=5 the 5-year average, which irons out boom and bust profits."""
    known = [e for e in eps if e[0] <= t]
    need = n * years
    if len(known) < need or t - known[-1][0] > (1.6 / n) * YEAR:
        return None
    return sum(e for _, e in known[-need:]) / years


def steady_eps(e, before, cap=PEAK):
    """Boom profits count only up to twice the average of the 4 years before (steady growth of 30% a year stays under that).

    Low P/Es at a profit peak (memory chips, refiners) are the classic trap. At least 30% of the profit always counts,
    so a young company with losses behind it is not treated as earning nothing.
    """
    return e if before is None or e <= 0 else min(e, max(cap * before, PEAK_FLOOR * e))


def match_currency(px, eps, options, shown_pe):
    """EPS turned into the currency the price is quoted in.

    Yahoo quotes London prices in pence but profits in pounds or dollars, and some Chinese and Mexican shares mix two
    currencies, without saying so. options: [(preferred, rate(time))]. The EPS is left alone unless it is clearly off
    (2.5 times or more away from Yahoo's own P/E) and one of the options brings it back in line.
    """
    n = reports_per_year(eps) if len(eps) >= 8 else None
    e = eps_at(eps, px[-1][0], n) if n and px else None
    if not e or e <= 0 or not shown_pe or shown_pe <= 0:
        return eps
    off = lambda k: abs(math.log(px[-1][1] / (e * k) / shown_pe))
    now = off(1.0)
    if now < math.log(2.5) or not options:
        return eps
    now_t = px[-1][0]
    best = min(options, key=lambda o: off(o[1](now_t)) - (0.25 if o[0] else 0))
    err = off(best[1](now_t))
    if err >= math.log(1.7) and err >= now - math.log(10):
        return eps
    fixed = [(t, v * best[1](t)) for t, v in eps]
    if not 0.05 < best[1](now_t) < 20:
        # Some Indian shares switch currency halfway through the list. With rates this far apart it shows per report.
        near = sorted(abs(v) for _, v in fixed[-8:])[4]
        if near > 0:
            fixed = [(t, v if v and abs(math.log(abs(v) / near)) < abs(math.log(abs(w) / near)) else w) for (t, v), (_, w) in zip(eps, fixed)]
    return fixed


def eps_before(eps, t, n):
    """Average yearly EPS of the 4 years before the latest one, so a boom does not lift its own yardstick."""
    a5, a1 = eps_at(eps, t, n, 5), eps_at(eps, t, n)
    return None if a5 is None or a1 is None else (5 * a5 - a1) / 4


def forward_ey(px, eps, fpe):
    """(steady, plain) earnings yield on next year's expected profit."""
    if not fpe or fpe <= 0 or not px:
        return None
    n = reports_per_year(eps) if len(eps) >= 8 else None
    t, p = px[-1]
    e = p / fpe
    return steady_eps(e, eps_before(eps, t, n) if n else None, PEAK_FWD) / p, e / p


def ey_series(px, eps, years=1, steady=False):
    """Monthly earnings yield (EPS / price) of one stock from what was known at the time."""
    n = reports_per_year(eps) if len(eps) >= 8 else None
    if not n:
        return {}
    out = {}
    for t, p in monthly(px):
        e = eps_at(eps, t, n, years)
        if steady and e is not None:
            e = steady_eps(e, eps_before(eps, t, n))
        if e is not None and p > 0:
            out[round(t / (28 * 86400))] = (t, max(-0.10, min(0.40, e / p)))
    return out


def fund_pe(holdings, key):
    """Monthly P/E of today's top holdings: weights on earnings yields, so losses count and one huge P/E cannot dominate.

    Returns (history, latest, weight covered, number of stocks).
    """
    hs = [(h["weight"] if h["weight"] > 0 else 1.0, h[key]) for h in holdings if h.get(key)]
    if not hs:
        return [], None, 0.0, 0
    last = max(max(s) for _, s in hs)
    hs = [(w, s) for w, s in hs if max(s) >= last - 1]
    full = sum(w for w, _ in hs)
    out = []
    for m in sorted({m for _, s in hs for m in s}):
        got = [(w, s[m]) for w, s in hs if m in s]
        w = sum(a for a, _ in got)
        if w < 0.7 * full:
            continue
        ey = sum(a * b[1] for a, b in got) / w
        if ey > 0.004:
            out.append((got[0][1][0], 1 / ey))
    return out, out[-1][1] if out else None, full, len(hs)


def yield_series(px, divs):
    """Monthly dividend yield. A "year" is the 340 days up to the latest payment, so pay dates that drift by a few
    weeks and small extra payments neither drop out nor count twice."""
    if len(divs) < 8 or not px:
        return []
    out = []
    for t, p in monthly(px):
        k = [d for d in divs if d[0] <= t]
        if k and p > 0 and t - k[-1][0] < 400 * 86400 and k[0][0] < t - YEAR:
            out.append((t, sum(v for d, v in k if d > k[-1][0] - 340 * 86400) / p))
    return out


def usable_yield(ys, now):
    """Latest yield, or None when one-off capital-gain payouts or a bad split adjustment make it meaningless."""
    v = sorted(y for t, y in ys if t >= now - 5 * YEAR and y > 0)
    if len(v) < 36 or ys[-1][1] < 0.005:
        return None
    mid = v[len(v) // 2]
    wild = sum(1 for y in v if not 0.5 < y / mid < 2) / len(v)
    return ys[-1][1] if 0.5 < ys[-1][1] / mid < 2 and wild < 0.15 else None


def whole_fund(eh):
    """P/E, P/B and P/cash flow of the whole fund. Yahoo gives them upside down (0.04 = P/E 25)."""
    def inv(v):
        return 1 / v if v and v > 0 else None
    pe, pb, pcf = inv(eh.get("pe")), inv(eh.get("pb")), inv(eh.get("pcf"))
    # Earnings above cash flow across a whole fund means a broken row (Brazil shows P/E 0.2), so do not use it.
    if pe is not None and (pe < 3 or (pcf is not None and pe < pcf)):
        pe = None
    return pe, pb, pcf


def part(label, value, score, weight, hint):
    return {"label": label, "value": value, "score": score, "weight": weight, "hint": hint}


def blend(parts):
    ok = [(p["score"], p["weight"]) for p in parts if p["score"] is not None]
    w = sum(b for _, b in ok)
    return sum(a * b for a, b in ok) / w if w > 0 else None


def fund_valuation(method, holdings, px, divs, tnx, now):
    """(score, parts, note); the score is None when too little of the fund could be measured."""
    f1 = lambda v: "–" if v is None else f"{v:.1f}"
    fp = lambda v: "–" if v is None else f"{v * 100:.2f}%"
    parts = []
    hist, cur, cover, count = fund_pe(holdings, "ey")
    equal = all(h["weight"] <= 0 for h in holdings)
    enough = (count >= 6 and (cover >= 0.20 or equal)) or (count >= 4 and cover >= 0.25 and not equal)
    s, avg = own_score(hist, cur, now) if enough else (None, None)
    note = "" if enough else f" · ข้อมูลไม่พอ (มีกำไรย้อนหลัง {count} หุ้น {cover * 100:.0f}% ของกอง)"
    w_pe = {FORWARD: 0.4, NORMAL: 0.4, YIELD: 0.3, INTL: 0.5, INCOME: 0.5}[method]
    parts.append(part("P/E เทียบอดีตของกลุ่มเอง", f"{f1(cur if enough else None)} (ปกติ {f1(avg)})", s, w_pe,
                      "ต่ำกว่าปกติ = ถูก · กำไรที่พุ่งผิดปกตินับแค่ 2 เท่าของเฉลี่ย 4 ปีก่อนหน้า" + note))
    plain = []  # the same score without the cap on boom profits, to spot "cheap only because profits peak"
    raw_hist, raw_cur, _, _ = fund_pe(holdings, "eyraw")
    raw_s, raw_avg = own_score(raw_hist, raw_cur, now) if enough else (None, None)
    plain.append((raw_s, w_pe))

    if method in (NORMAL, FORWARD):  # several years of profit side by side, so one boom year cannot make a group look cheap
        h2, c2, cv2, n2 = fund_pe(holdings, "ey5")
        s2, a2 = own_score(h2, c2, now) if n2 >= 5 else (None, None)
        parts.append(part("ราคาเทียบกำไรเฉลี่ย 5 ปี", f"{f1(c2)} (ปกติ {f1(a2)})", s2, 0.6 if method == NORMAL else 0.4, "ใช้กำไรหลายปี กันกำไรช่วงบูมทำให้ดูถูก"))
    if method == FORWARD:
        fw = [(h["weight"] if h["weight"] > 0 else 1.0, h["fey"]) for h in holdings if h.get("fey")]
        full = sum(w for w, _ in fw)
        ok = enough and len(fw) >= 6
        fpe = full / sum(w * y[0] for w, y in fw) if ok else None
        fraw = full / sum(w * y[1] for w, y in fw) if ok else None
        s2 = own_score([(t, v * FWD_RATIO) for t, v in hist], fpe, now)[0] if ok else None
        s2raw = own_score([(t, v * FWD_RATIO) for t, v in raw_hist], fraw, now)[0] if ok else None
        # Two companies carrying the forecast far beyond their size: trust the forecast half as much.
        top = sorted(((w * y[1], w) for w, y in fw), reverse=True)[:2]
        narrow = ok and sum(e for e, _ in top) * fraw / full > max(0.4, 1.5 * sum(w for _, w in top) / full)
        parts.append(part("P/E ล่วงหน้า 1 ปี", f"{f1(fpe)} (ปกติ {f1(avg * FWD_RATIO if avg else None)})", s2, 0.1 if narrow else 0.2,
                          "ใช้กำไรที่นักวิเคราะห์คาด" + (" · ลดน้ำหนักครึ่งหนึ่ง เพราะกำไรกระจุกอยู่ใน 2 หุ้น" if narrow else "")))
        plain.append((s2raw, 0.2))
    if method in (YIELD, INTL, INCOME):
        ys = yield_series(px, divs)
        y = usable_yield(ys, now)
        s2, a2 = own_score(ys, y, now, high_is_cheap=True)
        parts.append(part("ปันผลเทียบอดีตของตัวเอง", f"{fp(y)} (ปกติ {fp(a2)})", s2, 0.4 if method == YIELD else 0.5, "ปันผลสูงกว่าปกติ = ราคาถูก" + ("" if y is not None else " · ใช้ไม่ได้ (ข้อมูลไม่พอหรือมีปันผลพิเศษ)")))
        if method == YIELD:
            spread = []
            for t, v in ys:
                r = [x for tt, x in tnx if tt <= t + 4 * 86400]
                if r:
                    spread.append((t, v - r[-1] / 100))
            cs = spread[-1][1] if spread and y is not None else None
            s3, a3 = own_score(spread, cs, now, log=False, floor=0.004, high_is_cheap=True)
            parts.append(part("ปันผลลบ yield พันธบัตร 10 ปี", f"{fp(cs)} (ปกติ {fp(a3)})", s3, 0.3, "ยิ่งต่ำกว่าปกติ ยิ่งแพงเมื่อเทียบพันธบัตร"))
    val = blend(parts)
    before = blend([{"score": a, "weight": w} for a, w in plain] + [p for p in parts if not p["label"].startswith("P/E")])
    peak = val is not None and raw_s is not None and before - val >= 12 and before >= CHEAP
    if raw_s is not None and s is not None and abs(raw_cur / cur - 1) >= 0.05:
        parts.append(part("P/E จากกำไรล่าสุดตรงๆ", f"{f1(raw_cur)} (ปกติ {f1(raw_avg)})", raw_s, 0.0, "แสดงไว้เทียบ ไม่คิดคะแนน"))
    return val, parts, PEAK_NOTE if peak else None


def losing_money(h, val):
    """True when the last year ended in a loss: a P/E then rests on hoped-for profits and cannot say cheap or dear."""
    s = sorted(h["ey"].items()) if h.get("ey") else []
    if s and s[-1][1][1] <= 0:
        return True
    return val is None and h.get("margin") is not None and h["margin"] < 0


W_OWN, W_PEER = 0.7, 0.3


def latest_pe(h):
    """P/E on steady profits as of the latest price, or None after a loss."""
    ey = max(h["ey"].items())[1][1] if h.get("ey") else 0
    return 1 / ey if ey > 0.004 else None


def stock_valuation(h, peers_pe, now):
    """One stock: 70% against its own past (this year's and 5-year average profit), 30% against its industry (own past alone when peers_pe is None).

    Never against whatever else sits in the same fund, so a stock scores the same wherever it is listed."""
    s = sorted(h["ey"].items()) if h.get("ey") else []
    if s and s[-1][1][0] < now - 100 * 86400:
        return None  # profit reports stopped arriving: an old P/E says nothing about today's price
    hist = [(t, 1 / e) for _, (t, e) in s if e > 0.004]
    cur = 1 / s[-1][1][1] if s and s[-1][1][1] > 0.004 else None
    own = own_score(hist, cur, now, floor=0.10)[0]
    if own is not None and peers_pe and h.get("ey5"):  # US stocks: half on this year's profit, half on the 5-year average
        five = sorted(h["ey5"].items())
        if five[-1][0] == s[-1][0] and five[-1][1][1] > 0.004:
            long = own_score([(t, 1 / e) for _, (t, e) in five if e > 0.004], 1 / five[-1][1][1], now, floor=0.10)[0]
            own = own if long is None else (own + long) / 2
    peer = None
    if cur and peers_pe:
        peer = clamp01((1.5 - cur / peers_pe) / 1.0) * 100
    if own is None:
        return None
    return own if peer is None else W_OWN * own + W_PEER * peer
