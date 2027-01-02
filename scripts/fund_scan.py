"""Builds funds.json for the app's fund scanner (same format and scoring as Funds.kt).

Runs on GitHub Actions every 12 hours; the app downloads the result so it opens with fresh data
instead of scanning Yahoo Finance itself. Keep the formulas here in step with FundScore in Funds.kt.
"""
import csv
import io
import json
import math
import re
import sys
import time
import urllib.request
from datetime import date, datetime, timedelta

import yfinance as yf

import quality as qa
import stage as stages
import valuation as va

SECTORS = [
    ("XLK", "VGT", "เทคโนโลยี"), ("XLC", "VOX", "สื่อสาร"), ("XLY", "VCR", "สินค้าฟุ่มเฟือย"),
    ("XLP", "VDC", "สินค้าจำเป็น"), ("XLE", "VDE", "พลังงาน"), ("XLF", "VFH", "การเงิน"),
    ("XLV", "VHT", "สุขภาพ"), ("XLI", "VIS", "อุตสาหกรรม"), ("XLB", "VAW", "วัสดุ"),
    ("XLRE", "VNQ", "อสังหาริมทรัพย์"), ("XLU", "VPU", "สาธารณูปโภค"),
]
INTL = [("VEA", "EFA", "หุ้นประเทศพัฒนาแล้ว"), ("VWO", "IEMG", "หุ้นตลาดเกิดใหม่")]
COUNTRIES = [
    ("EWJ", "พัฒนาแล้ว", "ญี่ปุ่น", "VEA"), ("EWU", "พัฒนาแล้ว", "อังกฤษ", "VEA"),
    ("EWC", "พัฒนาแล้ว", "แคนาดา", "VEA"), ("EWG", "พัฒนาแล้ว", "เยอรมนี", "VEA"),
    ("EWQ", "พัฒนาแล้ว", "ฝรั่งเศส", "VEA"), ("EWL", "พัฒนาแล้ว", "สวิตเซอร์แลนด์", "VEA"),
    ("EWA", "พัฒนาแล้ว", "ออสเตรเลีย", "VEA"), ("EWS", "พัฒนาแล้ว", "สิงคโปร์", "VEA"),
    ("MCHI", "ตลาดเกิดใหม่", "จีน", "VWO"), ("INDA", "ตลาดเกิดใหม่", "อินเดีย", "VWO"),
    ("EWT", "ตลาดเกิดใหม่", "ไต้หวัน", "VWO"), ("EWY", "ตลาดเกิดใหม่", "เกาหลีใต้", "VWO"),
    ("EWZ", "ตลาดเกิดใหม่", "บราซิล", "VWO"), ("EWW", "ตลาดเกิดใหม่", "เม็กซิโก", "VWO"),
    ("EWM", "ตลาดเกิดใหม่", "มาเลเซีย", "VWO"), ("SET50", "ตลาดเกิดใหม่", "ไทย (SET50)", "VWO"),
]
BTC = "BTC-USD"  # bitcoin itself: IBIT only has prices since 2024, too few weeks for EMA200
OTHERS = [
    (BTC, "IBIT", "บิตคอยน์", "btc"), ("GLD", "IAU", "ทองคำ", "gold"),
    ("TLT", "IEF", "พันธบัตรรัฐบาลสหรัฐฯ ระยะยาว", "bond"), ("BND", "AGG", "พันธบัตรรวมสหรัฐฯ", "bond"),
]

# Thailand uses the SET50 stocks instead of the THD ETF. Update when SET revises the index (Jan 1 / Jul 1).
SET50_STOCKS = [x + ".BK" for x in "DELTA PTT ADVANC GULF AOT KTB KBANK PTTEP SCB CPALL TRUE BBL BDMS CPN SCC".split()]  # 15 largest by market value, Dec 2026
SET50_INDEX = ["^SET50.BK", "^SET.BK"]

# Cheap/expensive 60%, quality 25%, trend 15%. Dividend funds also count their dividend record.
W_VAL, W_FUND, W_EMA = 0.60, 0.25, 0.15
W_DIV = {"val": 0.45, "fund": 0.20, "div": 0.20, "ema": 0.15}
NO_DATA = "ข้อมูลไม่พอสำหรับบอกว่าถูกหรือแพง"


# Dividend & income group (after bitcoin/gold/bonds in the app). Not part of the 11-sector ranking.
DIV_PARENT = "DIV"
# Yahoo's sector name -> the sector fund whose holdings are the stock's peers. Same map in Funds.kt.
SECTOR_FUND = {
    "Technology": "XLK", "Communication Services": "XLC", "Consumer Cyclical": "XLY", "Consumer Defensive": "XLP",
    "Energy": "XLE", "Financial Services": "XLF", "Healthcare": "XLV", "Industrials": "XLI",
    "Basic Materials": "XLB", "Real Estate": "XLRE", "Utilities": "XLU",
}
DIVIDEND = [
    ("SCHD", "ปันผลสหรัฐฯ", "ปันผลคุณภาพ สหรัฐฯ", ""),
    ("VYM", "ปันผลสหรัฐฯ", "ปันผลสูง สหรัฐฯ", "ref"),
    ("VIG", "ปันผลสหรัฐฯ", "ปันผลเติบโต สหรัฐฯ", "ref"),
    ("HDV", "ปันผลสหรัฐฯ", "ปันผลสูงคุณภาพ สหรัฐฯ", "ref"),
    ("VYMI", "ปันผลต่างประเทศ", "ปันผลสูง ต่างประเทศ", ""),
    ("VNQ", "ปันผลอสังหาฯ", "อสังหาฯ (REIT)", ""),
    ("GPIQ", "Income", "เทคโนโลยี + ออปชันรับรายได้", "proxy:QQQ"),
    ("IAUI", "Income", "ทอง + ออปชันรับรายได้", "proxy:GLD"),
    ("QQQ", "อ้างอิง", "Nasdaq-100 (วัดความถูกแพงของ GPIQ)", "ref"),
]


TOP = 15  # holdings per fund where the fund company publishes its list; Yahoo itself only ever gives 10


def num(x):
    try:
        v = float(x)
    except (TypeError, ValueError):
        return None
    return None if math.isnan(v) or math.isinf(v) else v


def clamp01(x):
    return max(0.0, min(1.0, x))


def ema200(c):
    if len(c) < 200:
        return None
    e = sum(c[:200]) / 200
    k = 2 / 201
    for v in c[200:]:
        e = v * k + e * (1 - k)
    return e


def median(xs):
    v = sorted(x for x in xs if x is not None and x > 0)
    if not v:
        return None
    m = len(v) // 2
    return v[m] if len(v) % 2 else (v[m - 1] + v[m]) / 2


def ema_score(d, weekly=False):
    if d is None:
        return None
    return clamp01((50 - d * 100) / 60) * 100 if weekly else clamp01((10 - d * 100) / 25) * 100


def row_ema(r):
    """Weekly EMA200 when it exists (the app's default), otherwise daily."""
    w = r.get("emaDistW")
    return ema_score(w, True) if w is not None else ema_score(r.get("emaDist"))


def mix(parts):
    ok = [(v, w) for v, w in parts if v is not None]
    w = sum(p[1] for p in ok)
    return sum(v * w_ for v, w_ in ok) / w if w > 0 else None


def total(val, r):
    """No valuation, no score: quality and trend alone cannot say cheap or expensive."""
    return None if val is None else mix([(val, W_VAL), (r.get("fund"), W_FUND), (row_ema(r), W_EMA)])


def macro_total(r):
    """Bitcoin, gold and bonds: their measures foretell returns only loosely, so scores count half as far from 50.

    The cheap/dear label still uses the full score. Bitcoin leaves EMA200 out: its 200-week average already covers it.
    """
    parts = [(None if f["score"] is None else 50 + (f["score"] - 50) / 2, f["weight"]) for f in r["factors"]]
    return None if r["val"] is None else mix(parts + ([] if r["sym"] == BTC else [(row_ema(r), W_EMA)]))


def div_score(r):
    y, g, n = r.get("dyld"), r.get("dgrow"), r.get("dyears")
    parts = [p for p in (None if y is None else clamp01(y / 0.05), None if g is None else clamp01((g + 0.05) / 0.15),
                         None if n is None else clamp01(n / 5)) if p is not None]
    return sum(parts) / len(parts) * 100 if parts else None


_PAID = {}  # symbol -> [(epoch seconds, dividend)], kept from the daily price request


def last_year(paid, now):
    """Payments of the latest 12 months. Dates move a few days between years, so allow 15 days more,
    but never a payment 350 days or more before the latest one: that is last year's of the same kind."""
    got = [p for p in paid if now - 380 * 86400 < p[0] <= now]
    return [v for t, v in got if got[-1][0] - t < 350 * 86400]


def paid_yield(paid, price, now):
    """Dividends really paid over the latest 12 months / price; 0.0 when none were paid."""
    return sum(last_year(paid, now)) / price if price else None


def one_off(paid, now):
    """True when one unusually large payment more than doubled the year's dividends, so the yield will not last."""
    this, before = last_year(paid, now), last_year(paid, now - 365 * 86400)
    if not this or not before or sum(this) <= 2 * sum(before):
        return False
    rest = [v for _, v in paid]
    rest.remove(max(this))
    top = sorted(this)
    if len(top) > 1 and top[-1] <= 2.5 * top[-2]:
        return False  # several payments went up together: a raise, not a one-off
    return max(this) > 2.5 * median(rest)


def history(sym, period="2y", interval="1d"):
    """[(epoch seconds, close)], oldest first."""
    for attempt in range(3):
        try:
            h = yf.Ticker(sym).history(period=period, interval=interval, auto_adjust=False)
            if interval == "1d" and "Dividends" in h:
                _PAID[sym] = [(t.timestamp(), float(v)) for t, v in h["Dividends"].items() if v > 0]
            c = [(t.timestamp(), num(v)) for t, v in h["Close"].items()]
            c = [x for x in c if x[1] is not None]
            if c:
                return c
        except Exception as e:  # noqa: BLE001
            print(f"  history {sym}: {e}", file=sys.stderr)
        time.sleep(2 * (attempt + 1))
    return []


def dca_zone(bars):
    """True when the weekly candle of this week or last touched its EMA200 and the price is still within 5% of the line.

    bars = [(high, low, close)], oldest first. Same rule as DcaZone in Chart.kt; shown only, never scored.
    """
    if len(bars) < 201:
        return False
    k = 2 / 201
    e = before = sum(b[2] for b in bars[:200]) / 200
    for b in bars[200:]:
        before, e = e, b[2] * k + e * (1 - k)
    touched = any(low <= line <= high for (high, low, _), line in zip(bars[-2:], (before, e)))
    return touched and abs(bars[-1][2] / e - 1) <= 0.05


def weekly_marks(sym):
    """{"dca", "stage"} from the whole weekly history, so both match the app's chart."""
    for attempt in range(2):
        try:
            h = yf.Ticker(sym).history(period="max", interval="1wk", auto_adjust=False).dropna(subset=["High", "Low", "Close"])
            if len(h) < stages.MIN_WEEKS and sym.startswith("^"):  # Yahoo gives an index one row for "max"
                h = yf.Ticker(sym).history(start="1990-01-01", interval="1wk", auto_adjust=False).dropna(subset=["High", "Low", "Close"])
            if len(h):
                bars = stages.fold_live(list(h.index), [(float(a), float(b), float(c)) for a, b, c in zip(h["High"], h["Low"], h["Close"])])
                return {"dca": dca_zone(bars), "stage": stages.stage(bars)}
        except Exception as e:  # noqa: BLE001
            print(f"  weekly {sym}: {e}", file=sys.stderr)
        time.sleep(2 * (attempt + 1))
    return {"dca": False, "stage": 0}


def closes(sym, period="2y", interval="1d"):
    return [v for _, v in history(sym, period, interval)]


def reported_eps(sym):
    """[(report time, EPS without one-off items)], oldest first, about 14 years."""
    for attempt in range(2):
        try:
            q = yf.Ticker(sym).get_earnings_dates(limit=60).dropna(subset=["Reported EPS"])
            got = {}
            for t, row in q.iterrows():
                got[t.timestamp()] = (float(row["Reported EPS"]), num(row.get("EPS Estimate")))
            out = []
            for t in sorted(got):  # the same report is sometimes listed twice a few days apart
                if not out or t - out[-1][0] > 20 * 86400:
                    out.append((t, *got[t]))
            return va.clean_eps(out)
        except Exception as e:  # noqa: BLE001
            print(f"  eps {sym}: {e}", file=sys.stderr)
        time.sleep(2)
    return []


def info(sym):
    for attempt in range(3):
        try:
            i = yf.Ticker(sym).info
            if i:
                return i
        except Exception as e:  # noqa: BLE001
            print(f"  info {sym}: {e}", file=sys.stderr)
        time.sleep(2 * (attempt + 1))
    return {}


CASH_LINES = {"XTSLA", "VRTPX"}  # money-market and in-house fund lines inside ETFs, not stocks


def fix_symbol(sym):
    """Yahoo's fund lists carry some symbols its own price pages do not know. Same rules in Funds.kt."""
    if re.fullmatch(r"\d{6}\.KQ", sym):      # Korean main-board stocks labelled as KOSDAQ
        return sym[:-3] + ".KS"
    if re.fullmatch(r"\d{5}", sym):          # Hong Kong without its suffix
        return sym[1:] + ".HK" if sym[0] == "0" else sym + ".HK"
    if re.fullmatch(r"[A-Z]{4}\d{1,2}", sym):  # Brazil without its suffix
        return sym + ".SA"
    return sym


_FX = {}


def rate_to(price_cur, eps_cur):
    """Function(time) giving how much one unit of the profit's currency is worth in the price's currency; London quotes pence."""
    pence = {"GBp": "GBP", "ZAc": "ZAR", "ILA": "ILS"}
    base, k = pence.get(price_cur, price_cur), 100.0 if price_cur in pence else 1.0
    if base == eps_cur:
        return lambda t: k
    pair = f"{eps_cur}{base}=X"
    if pair not in _FX:
        _FX[pair] = history(pair, "max", "1wk")
    fx = _FX[pair]
    return (lambda t: k * next((v for tt, v in reversed(fx) if tt <= t), fx[0][1])) if fx else None


_STOCKS = {}


def stock(sym, name, weight):
    """The same company sits in several funds, so fetch it once."""
    if sym not in _STOCKS:
        _STOCKS[sym] = fetch_stock(sym)
    return {**_STOCKS[sym], "name": name or sym, "weight": weight}


def fetch_stock(sym):
    c = closes(sym)
    price = c[-1] if c else None
    e = ema200(c)
    dist = price / e - 1 if price and e else None
    wpx = history(sym, "10y", "1wk")
    wk = [v for _, v in wpx]
    ew = ema200(wk)
    dist_w = (price or wk[-1]) / ew - 1 if ew and (price or wk) else None
    i = info(sym)
    if price is None:
        price = num(i.get("currentPrice"))
    target = num(i.get("targetMeanPrice"))
    up = target / price - 1 if target and price else None
    pe = num(i.get("trailingPE")) or num(i.get("forwardPE"))
    roe = num(i.get("returnOnEquity"))
    de = num(i.get("debtToEquity"))
    de = de / 100 if de is not None else None
    if (i.get("industry") or "").startswith(qa.BANKLIKE):
        de = None  # borrowing is their business; judged on equity/assets below
    margin = num(i.get("profitMargins"))
    growth = num(i.get("earningsGrowth"))
    eps = reported_eps(sym)
    cur, fin = i.get("currency"), i.get("financialCurrency")
    if cur:
        opts = [(c == fin, rate_to(cur, c)) for c in dict.fromkeys(x for x in (fin, {"GBp": "GBP"}.get(cur, cur), "USD") if x) if c != cur]
        fixed = va.match_currency(wpx, eps, [o for o in opts if o[1]], num(i.get("trailingPE")) or num(i.get("forwardPE")))
        if fixed is not eps:
            print(f"  {sym}: profits converted to {cur}")
            eps = fixed
    nets, revs, eq_assets = statements(sym, i.get("industry"))
    dl, dv, ds = qa.debt(i.get("industry"), de, num(i.get("totalDebt")), num(i.get("totalCash")), num(i.get("ebitda")), eq_assets)
    f, med, up_share, qtext = qa.quality(qa.yearly_eps(eps), nets, revs, margin, roe, ds)
    return {"ey": va.ey_series(wpx, eps, steady=True), "eyraw": va.ey_series(wpx, eps), "ey5": va.ey_series(wpx, eps, 5),
            "fey": va.forward_ey(wpx, eps, num(i.get("forwardPE"))),
            "group": SECTOR_FUND.get(i.get("sector")) if i.get("country") == "United States" else None,
            "sym": sym, "name": sym, "weight": 0.0, "price": price, "target": target, "upside": up,
            "emaDist": dist, "pe": pe, "roe": roe, "score": None, "de": de, "margin": margin, "growth": growth, "fund": f, "emaDistW": dist_w,
            "growthMed": med, "upShare": up_share, "quality": qtext, "profits": qa.profit_years(qa.yearly_eps(eps), nets), "debtLabel": dl, "debt": dv, **weekly_marks(sym),
            "yld": paid_yield(_PAID[sym], price, time.time()) if sym in _PAID else None, "yldOnce": one_off(_PAID.get(sym, []), time.time())}


def statements(sym, industry):
    """Yearly net profit and revenue (oldest first, about 4 years), and equity/assets for banks and insurers."""
    nets, revs, ratio = [], [], None
    for attempt in range(2):
        try:
            t = yf.Ticker(sym)
            inc = t.income_stmt
            for c in sorted(inc.columns):
                n, v = (num(inc.at[k, c]) if k in inc.index else None for k in ("Net Income", "Total Revenue"))
                if n is not None:
                    nets.append(n)
                    revs.append(v)
            if (industry or "").startswith(qa.BANKLIKE):
                bs = t.balance_sheet
                for c in sorted(bs.columns, reverse=True):
                    e, a = (num(bs.at[k, c]) if k in bs.index else None for k in ("Stockholders Equity", "Total Assets"))
                    if e is not None and a:
                        ratio = e / a
                        break
            return nets, revs, ratio
        except Exception as ex:  # noqa: BLE001
            print(f"  statements {sym}: {ex}", file=sys.stderr)
            nets, revs = [], []
        time.sleep(2)
    return nets, revs, ratio


def fund_debt(hs):
    """The debt yardstick most of the fund uses, averaged by weight, as ready text."""
    by = {}
    for h in hs:
        m = re.match(r"-?[\d.]+", h.get("debt") or "")
        if h.get("debtLabel") and m:
            by.setdefault(h["debtLabel"], []).append((h["weight"] if h["weight"] > 0 else 1.0, float(m.group())))
    if not by:
        return None, None
    k = max(by, key=lambda x: sum(a for a, _ in by[x]))
    v = sum(a * b for a, b in by[k]) / sum(a for a, _ in by[k])
    return k, f"{v:.1f}%" if k == "ทุน/สินทรัพย์" else f"{v:.2f} เท่า"


def pe_agg(hs):
    """Fund P/E the way index providers compute it: weighted harmonic mean, so one huge P/E cannot dominate."""
    sw = sinv = 0.0
    for h in hs:
        pe = h.get("pe")
        if pe is None or pe <= 0:
            continue
        w = h["weight"] if h["weight"] > 0 else 1.0
        sw += w
        sinv += w / pe
    return sw / sinv if sinv > 0 else None


def weighted(hs, key):
    sw = sv = 0.0
    for h in hs:
        v = h.get(key)
        if v is None:
            continue
        w = h["weight"] if h["weight"] > 0 else 1.0
        sw += w
        sv += w * v
    return sv / sw if sw > 0 else None


def dividends(sym):
    try:
        d = yf.Ticker(sym).dividends
        return [] if d is None else [(t.timestamp(), float(v)) for t, v in d.items()]
    except Exception as ex:  # noqa: BLE001
        print(f"  dividends {sym}: {ex}", file=sys.stderr)
        return []


def div_stats(sym, price):
    """Real 12-month yield, 5-year growth of yearly dividends, years paid of the last 5 full years."""
    try:
        d = yf.Ticker(sym).dividends
        if d is None or len(d) == 0:
            return None, None, None
        now = time.time()
        ttm = sum(float(v) for t, v in d.items() if t.timestamp() > now - 365 * 86400)
        yld = ttm / price if price and ttm > 0 else None
        year = time.gmtime().tm_year
        per = {}
        for t, v in d.items():
            per[t.year] = per.get(t.year, 0.0) + float(v)
        years = sum(1 for y in range(year - 5, year) if per.get(y, 0) > 0)
        a, b = per.get(year - 5, 0), per.get(year - 1, 0)
        growth = (b / a) ** 0.25 - 1 if a > 0 and b > 0 else None
        return yld, growth, float(years)
    except Exception as ex:  # noqa: BLE001
        print(f"  dividends {sym}: {ex}", file=sys.stderr)
        return None, None, None


def spdr_list(sym):
    """[(symbol, name, weight)] and the date from State Street's daily holdings file."""
    import openpyxl
    u = f"https://www.ssga.com/us/en/intermediary/library-content/products/fund-data/etfs/us/holdings-daily-us-en-{sym.lower()}.xlsx"
    raw = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60).read()
    rows = [list(r) for r in openpyxl.load_workbook(io.BytesIO(raw)).active.iter_rows(values_only=True)]
    at = next(i for i, r in enumerate(rows) if "Ticker" in r and "Weight" in r)
    asof = next(re.search(r"\d{1,2}-[A-Z][a-z]{2}-\d{4}", str(c)) for r in rows[:at] for c in r if "As of" in str(c))
    t, n, w = (rows[at].index(k) for k in ("Ticker", "Name", "Weight"))
    return [(r[t], r[n], (num(r[w]) or 0) / 100) for r in rows[at + 1:] if len(r) > max(t, n, w)], datetime.strptime(asof.group(), "%d-%b-%Y").date()


def invesco_list(sym):
    """The same from Invesco."""
    u = f"https://dng-api.invesco.com/cache/v1/accounts/en_US/shareclasses/{sym}/holdings/fund?idType=ticker&interval=monthly&productType=ETF"
    d = json.loads(urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60).read())
    return ([(h.get("ticker"), h.get("issuerName"), (num(h.get("percentageOfTotalNetAssets")) or 0) / 100) for h in d["holdings"]],
            date.fromisoformat(d["effectiveDate"]))


def clean_holdings(rows, asof, yahoo, today):
    """The TOP largest stocks, or None when the list is old, incomplete or does not look like the same fund as Yahoo's."""
    if (today - asof).days > 45:
        return None
    best = {}
    for s, name, w in rows:
        s = str(s or "").strip().replace(".", "-").replace("/", "-")
        if re.fullmatch(r"[A-Z]{1,5}(-[A-Z])?", s) and s not in CASH_LINES and w > 0:
            best[s] = (s, str(name or s).strip(), w)
    top = sorted(best.values(), key=lambda x: -x[2])[:TOP]
    if len(top) < TOP or not 0.25 <= sum(x[2] for x in top) <= 1.0:
        return None
    if yahoo and len({x[0] for x in top} & set(yahoo)) < 0.7 * len(yahoo):
        return None
    return top


def company_holdings(sym, yahoo):
    """TOP holdings from the fund company's own list; None means use Yahoo's 10."""
    read = spdr_list if sym in {s for s, _, _ in SECTORS} else invesco_list if sym == "QQQ" else None
    if read is None:
        return None
    for attempt in range(3):
        try:
            got = clean_holdings(*read(sym), yahoo, date.today())
            if got is None:
                print(f"  holdings {sym}: company list not usable, keeping Yahoo's", file=sys.stderr)
            return got
        except Exception as e:  # noqa: BLE001
            print(f"  holdings {sym}: {e!r}", file=sys.stderr)
            time.sleep(5 * (attempt + 1))
    return None


def etf(sym, alt, sector, other=False, intl=False, parent="", kind="", tnx=()):
    idx = sym
    if sym == "SET50":
        c = []
        for idx in SET50_INDEX:
            c = closes(idx)
            if c:
                break
    else:
        c = closes(sym)
    if not c:
        raise RuntimeError("no prices")
    price = c[-1]
    e = ema200(c)
    dist = price / e - 1 if e else None
    wpx = history(idx, "10y", "1wk")
    ema_w = ema200([v for _, v in wpx])
    dist_w = price / ema_w - 1 if ema_w else None
    old = [v for t, v in wpx if t <= time.time() - 365 * 86400]
    i = info(idx)
    yld = paid_yield(_PAID[idx], price, time.time()) if idx in _PAID and sym != "SET50" else None
    exp = num(i.get("netExpenseRatio"))
    exp = exp / 100 if exp is not None else None
    holdings, whole = [], (None, None, None)
    if sym == "SET50":
        for s_ in SET50_STOCKS:
            holdings.append(stock(s_, s_.replace(".BK", ""), 0.0))
        ys = [h["yld"] for h in holdings if h["yld"] is not None]
        yld = sum(ys) / len(ys) if ys else None  # an index pays nothing itself: plain average of its 15 stocks
    elif not other and not kind.startswith("proxy:"):
        try:
            fd = yf.Ticker(sym).funds_data
            top = [(fix_symbol(str(s)), str(row.get("Name", s)), num(row.get("Holding Percent")) or 0.0)
                   for s, row in list(fd.top_holdings.iterrows())[:10] if str(s) not in CASH_LINES]
            for s, name, w in company_holdings(sym, [t[0] for t in top]) or top:
                holdings.append(stock(s, name, w))
            eh = fd.equity_holdings.iloc[:, 0]
            whole = va.whole_fund({"pe": num(eh.get("Price/Earnings")), "pb": num(eh.get("Price/Book")), "pcf": num(eh.get("Price/Cashflow"))})
        except Exception as ex:  # noqa: BLE001
            print(f"  holdings {sym}: {ex}", file=sys.stderr)
    now = time.time()
    for h in holdings:
        h["loss"] = va.losing_money(h, va.stock_valuation(h, None, now))
        if h["loss"]:
            h["pe"] = None  # Yahoo's P/E here is a forecast one
    val, parts, warn = None, [], None
    if not other and not kind.startswith("proxy:"):
        method = va.METHOD.get(sym) or (va.INTL if intl or parent in ("VEA", "VWO") else
                                        va.INCOME if parent == DIV_PARENT and sym != "QQQ" else va.FORWARD)
        val, parts, warn = va.fund_valuation(method, holdings, wpx, dividends(sym) if sym != "SET50" else [], tnx, now)
    for h in holdings:
        for k in ("ey", "eyraw", "ey5", "fey", "group"):
            h.pop(k, None)
    fund = weighted(holdings, "fund")
    marks = weekly_marks(idx)
    if sym == "SET50" and not marks["stage"]:
        marks = weekly_marks(SET50_INDEX[1])  # the SET50 index itself has no long weekly history
    return {
        "sym": sym, "alt": alt, "sector": sector, "price": price, "ema": e, "emaDist": dist,
        "upside": weighted(holdings, "upside"), "pe": whole[0] or pe_agg(holdings), "pb": whole[1], "pcf": whole[2], "val": val, "valParts": parts, "warn": warn, "roe": weighted(holdings, "roe"),
        "yld": yld, "yldOnce": sym != "SET50" and one_off(_PAID.get(idx, []), time.time()), "expense": exp, "score": None, "holdings": holdings,
        "err": NO_DATA if val is None and not other and not kind.startswith("proxy:") else None,
        "other": other, "de": weighted(holdings, "de"), "margin": weighted(holdings, "margin"),
        "growth": weighted(holdings, "growth"), "fund": fund,
        "growthMed": weighted(holdings, "growthMed"), "upShare": weighted(holdings, "upShare"), **dict(zip(("debtLabel", "debt"), fund_debt(holdings))), "peRef": None, "factors": [],
        "intl": intl, "parent": parent, "emaW": ema_w, "emaDistW": dist_w, **marks,
        **({"chg1y": price / old[-1] - 1} if other and old else {}),
        **dict(zip(("dyld", "dgrow", "dyears"), div_stats(sym, price) if parent == DIV_PARENT and kind != "ref" else (None, None, None))),
    }


def fred(series_id):
    """Latest value of a FRED series. FRED is sometimes slow, so retry with a long timeout."""
    start = (date.today() - timedelta(days=45)).isoformat()
    last_err = None
    for attempt in range(4):
        try:
            req = urllib.request.Request(
                f"https://fred.stlouisfed.org/graph/fredgraph.csv?id={series_id}&cosd={start}",
                headers={"User-Agent": "Mozilla/5.0"})
            text = urllib.request.urlopen(req, timeout=90).read().decode()
            vals = [num(line.split(",", 1)[1]) for line in text.strip().splitlines()[1:] if "," in line]
            vals = [v for v in vals if v is not None]
            if vals:
                return vals[-1]
            last_err = RuntimeError("FRED ไม่มีข้อมูล")
        except Exception as e:  # noqa: BLE001
            last_err = e
        time.sleep(10 * (attempt + 1))
    raise last_err


def real_yields():
    """Treasury's own inflation-adjusted yields {"5 YR": 2.7, "10 YR": ..., "30 YR": ...}; FRED (10-year only) as a backup."""
    err = None
    for y in (date.today().year, date.today().year - 1):
        try:
            u = ("https://home.treasury.gov/resource-center/data-chart-center/interest-rates/daily-treasury-rates.csv/"
                 f"{y}/all?type=daily_treasury_real_yield_curve&field_tdr_date_value={y}&page&_format=csv")
            text = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60).read().decode()
            rows = list(csv.DictReader(io.StringIO(text)))
            got = {k: num(v) for k, v in rows[0].items() if k.endswith("YR")} if rows else {}
            if got.get("10 YR") is not None:
                return got
        except Exception as e:  # noqa: BLE001
            err = e
    print(f"  treasury real yields: {err}", file=sys.stderr)
    return {"10 YR": fred("DFII10")}


def cpi():
    """US consumer prices by month {(year, month): index} since 1970.

    The long history comes from a public copy on GitHub and the last 10 years from BLS itself, which only answers a few
    requests a day without a key. Either one alone is enough to go on.
    """
    def get(u):
        return urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60).read().decode()

    out, y = {}, date.today().year
    try:
        for r in csv.reader(io.StringIO(get("https://raw.githubusercontent.com/datasets/cpi-us/main/data/cpiai.csv"))):
            if len(r) > 1 and r[0][:4].isdigit() and int(r[0][:4]) >= 1970 and num(r[1]):
                out[(int(r[0][:4]), int(r[0][5:7]))] = float(r[1])
    except Exception as e:  # noqa: BLE001
        print(f"  cpi history: {e}", file=sys.stderr)
    for a in ([y - 9] if out else range(1970, y + 1, 10)):
        try:
            d = json.loads(get(f"https://api.bls.gov/publicAPI/v2/timeseries/data/CUUR0000SA0?startyear={a}&endyear={min(a + 9, y)}"))
            for r in d["Results"]["series"][0]["data"]:
                if r["period"] != "M13" and num(r["value"]) is not None:
                    out[(int(r["year"]), int(r["period"][1:]))] = float(r["value"])
        except Exception as e:  # noqa: BLE001
            print(f"  BLS {a}: {e!r}", file=sys.stderr)
    if not out:
        raise RuntimeError("ไม่มีข้อมูลเงินเฟ้อ")
    if max(out) < (y - 1, date.today().month):
        raise RuntimeError(f"ข้อมูลเงินเฟ้อเก่าเกินไป {max(out)}")
    return out


def mvrv():
    """Bitcoin's market value against what its holders paid, from blockchain data (shown only, not scored)."""
    start = (date.today() - timedelta(days=10)).isoformat()
    for u, pick in (
        ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics?assets=btc&metrics=CapMVRVCur&frequency=1d&start_time=" + start,
         lambda d: [num(r.get("CapMVRVCur")) for r in d["data"]]),
        ("https://api.blockchain.info/charts/mvrv?timespan=30days&format=json", lambda d: [num(r["y"]) for r in d["values"]]),
    ):
        try:
            raw = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60).read()
            got = [v for v in pick(json.loads(raw)) if v]
            if got:
                return got[-1]
        except Exception as e:  # noqa: BLE001
            print(f"  mvrv: {e}", file=sys.stderr)
    return None


def pct(x):
    return "–" if x is None else f"{x:.2f}%"


def macro_factors(sym, kind, m, year=None):
    """(factors, valuation score). Only true cheap/expensive factors feed the valuation; tailwinds count in the total alone."""
    def fail(key):
        return " · ดึงไม่สำเร็จ: " + m["err"].get(key, "ข้อมูลไม่พอ")

    now, out, vals = time.time(), [], 1
    if kind == "bond":
        key, name, real_key = ("y30", "30 ปี", "30 YR") if sym == "TLT" else ("y5", "5 ปี", "5 YR")
        cur = m[key][-1][1] if m[key] else None
        ser = ser_infl = m["over_inflation"].get(key, [])
        s = va.extra_yield_score(ser)
        out.append(va.part(f"Yield {name} หลังหักเงินเฟ้อระยะยาว", "–" if not ser else f"{ser[-1][1]:.2f}% ({cur:.2f}% − {cur - ser[-1][1]:.2f}%)", s, 0.55,
                           "เทียบทุกเดือนตั้งแต่ปี 2000: ได้มากที่สุด = 100" + ("" if s is not None else fail("cpi"))))
        ser = m["over_bills"].get(key, [])
        s = va.extra_yield_score(ser)
        out.append(va.part(f"Yield {name} ลบดอกเบี้ย 3 เดือน", pct(ser[-1][1] if ser else None), s, 0.30,
                           "ส่วนที่ได้เพิ่มจากการถือยาว เทียบตั้งแต่ปี 2000" + ("" if s is not None else fail("bill"))))
        vals = 2
        rl = m["real"].get(real_key)
        if rl is not None and cur is not None:
            cheaper = ser_infl and rl > ser_infl[-1][1]
            out.append(va.part(f"ดอกเบี้ยแท้จริงที่ตลาดให้ {name}", pct(rl), None, 0.0,
                               f"ดูประกอบ ไม่คิดคะแนน · ตลาดคาดเงินเฟ้อเฉลี่ย {cur - rl:.1f}%" + (" ถ้าเป็นจริง พันธบัตรถูกกว่าที่คะแนนบอก" if cheaper else "")))
    elif kind == "gold":
        ser = m["goldreal"]
        cur = ser[-1][1] if ser else None
        s = va.percentile_score(ser, cur)
        mid = sorted(v for _, v in ser)[len(ser) // 2] if ser else None
        out.append(va.part("ราคาทองหลังหักเงินเฟ้อ เทียบตั้งแต่ปี 2000", "–" if cur is None else f"${cur:,.0f} (กลาง ${mid:,.0f})", s, 0.50,
                           "แพงกว่าทุกช่วงในอดีต = 0 · ใช้มองระยะ 10 ปี ไม่บอกทิศทาง 1-5 ปี" + ("" if s is not None else fail("cpi"))))
        rl = m["real"].get("10 YR")
        s = None if rl is None else clamp01((3.0 - rl) / 3.0) * 100
        out.append(va.part("ดอกเบี้ยแท้จริง 10 ปี (แรงหนุน)", pct(rl), s, 0.20, "ต่ำ = หนุนทองคำ (0% หรือต่ำกว่า = เต็ม)" + ("" if s is not None else fail("real"))))
        s = clamp01((1.1 - m["dxy"] / m["dxyavg"]) / 0.2) * 100 if m["dxy"] and m["dxyavg"] else None
        val = "–" if m["dxy"] is None else f"{m['dxy']:.1f}"
        avg = "–" if m["dxyavg"] is None else f"{m['dxyavg']:.1f}"
        out.append(va.part("ดัชนีดอลลาร์เทียบค่าเฉลี่ย 5 ปี (แรงหนุน)", f"{val} (เฉลี่ย {avg})", s, 0.15,
                           "ดอลลาร์อ่อนกว่าค่าเฉลี่ย = หนุนทองคำ" + ("" if s is not None else fail("dxy"))))
    elif kind == "btc":
        ser = m["btcmult"]
        cur = ser[-1][1] if ser else None
        s = va.percentile_score(ser, cur)
        out.append(va.part("ราคาเทียบเส้นเฉลี่ย 200 สัปดาห์", "–" if cur is None else f"{cur:.2f} เท่า", s, 0.70,
                           "เทียบกับทุกสัปดาห์ในอดีต: ถูกที่สุด = 100 แพงที่สุด = 0" + ("" if s is not None else fail("btc"))))
        dd = m["btc"] / m["btchigh"] - 1 if m["btc"] and m["btchigh"] else None
        s = None if dd is None else clamp01(-dd / 0.8) * 100
        out.append(va.part("ห่างจากจุดสูงสุดเดิม", "–" if dd is None else f"{dd * 100:.1f}%", s, 0.30,
                           "ลงจากยอด 80% ขึ้นไป = เต็ม" + ("" if s is not None else fail("btc"))))
        vals = 2
        if m["mvrv"]:
            out.append(va.part("MVRV (ราคาเทียบต้นทุนเฉลี่ยผู้ถือ)", f"{m['mvrv']:.2f} เท่า", None, 0.0,
                               "ดูประกอบ ไม่คิดคะแนน · ก้นรอบปี 2015, 2018, 2022 อยู่ที่ 0.56-0.78"))
    if year is not None:
        out.append(va.part(f"ราคา {sym} เทียบปีก่อน", f"{year * 100:+.1f}%", None, 0.0,
                           "ดูประกอบ ไม่คิดคะแนน" + (" · ไม่รวมดอกเบี้ยที่ได้รับ" if kind == "bond" else "")))
    head = out[:vals]
    return out, va.blend(head) if head[0]["score"] is not None else None


def load_macro():
    m = {"err": {}}

    def safe(key, f, empty):
        try:
            return f() or empty
        except Exception as e:  # noqa: BLE001
            m["err"][key] = str(e)[:80]
            return empty

    def rates(sym):  # very old Yahoo rate data was quoted x10
        return [(t, v / 10 if v > 20 else v) for t, v in history(sym, "10y", "1wk")]

    def monthly_rates(sym):  # one value a month since 2000, like gold; the latest is today's
        got = {}
        for t, v in history(sym, "max", "1mo"):
            d = time.gmtime(t + 3 * 86400)  # month bars start on the 1st, New York time
            if d.tm_year >= 2000:  # the 1980s' extreme rates would make every later bond look dear
                got[(d.tm_year, d.tm_mon)] = (t, v / 10 if v > 20 else v)
        return got

    m["y10"] = safe("y10", lambda: rates("^TNX"), [])
    dxy = safe("dxy", lambda: closes("DX-Y.NYB", "5y", "1wk"), [])
    btc = safe("btc", lambda: history("BTC-USD", "max", "1wk"), [])
    if len(btc) < 300:  # Yahoo may switch "max" to monthly bars
        btc = safe("btc", lambda: history("BTC-USD", "10y", "1wk"), [])
    c = [v for _, v in btc]
    m["real"] = safe("real", real_yields, {})
    gold, prices = safe("gold", lambda: history("GC=F", "max", "1mo"), []), safe("cpi", cpi, {})
    m["mvrv"], bills = safe("mvrv", mvrv, None), safe("bill", lambda: monthly_rates("^IRX"), {})
    trend = va.inflation_trend(prices)
    m["over_inflation"], m["over_bills"] = {}, {}
    for key, sym in (("y30", "^TYX"), ("y5", "^FVX")):
        ys = safe(key, lambda s=sym: monthly_rates(s), {})
        m[key] = [ys[k] for k in sorted(ys)]
        m["over_inflation"][key] = [(ys[k][0], ys[k][1] - trend(*k)) for k in sorted(ys) if trend(*k) is not None]
        m["over_bills"][key] = [(ys[k][0], ys[k][1] - bills[k][1]) for k in sorted(ys) if k in bills]
    if gold and prices:
        latest = prices[max(prices)]
        real = []
        for t, v in gold:
            d = time.gmtime(t + 3 * 86400)
            known = [k for k in prices if k <= (d.tm_year, d.tm_mon)]  # a month can be missing (Oct 2025 was never published)
            if known:
                real.append((t, v * latest / prices[max(known)]))
        m["goldreal"] = real
    else:
        m["goldreal"] = []
    m.update({
        "dxy": dxy[-1] if dxy else None, "dxyavg": sum(dxy) / len(dxy) if dxy else None,
        "btc": c[-1] if c else None, "btchigh": max(c) if c else None,
        "btcmult": [(btc[i][0], c[i] / (sum(c[i - 199:i + 1]) / 200)) for i in range(199, len(c))],
    })
    return m


def value_stocks(out):
    """Second pass, once every sector fund is known: one score per stock, the same in every fund that holds it."""
    names = {s: n for s, _, n in SECTORS}
    member, ref = {}, {}
    for r in out:
        if r["sym"] in names and r["holdings"]:
            ref[r["sym"]] = median([va.latest_pe(_STOCKS[h["sym"]]) for h in r["holdings"]])
            for h in r["holdings"]:
                member[h["sym"]] = r["sym"]  # the fund's own choice of industry wins over Yahoo's
    now, done = time.time(), {}
    for r in out:
        for h in r["holdings"]:
            sym = h["sym"]
            if sym not in done:
                g = member.get(sym) or _STOCKS[sym]["group"]
                peers = ref.get(g)
                val = None if h["loss"] else va.stock_valuation(_STOCKS[sym], peers, now)
                pe = None if h["loss"] else va.latest_pe(_STOCKS[sym])
                done[sym] = {"pe": pe if val is not None and pe else h["pe"], "val": val, "score": total(val, h), "peerPe": peers, "peerGroup": names.get(g) if peers else None}
            h.update(done[sym])
        r["holdings"].sort(key=lambda h: h["score"] if h["score"] is not None else -1, reverse=True)


def main():
    jobs = [(s, a, n, False, False, "", "") for s, a, n in SECTORS]
    jobs += [(s, a, n, False, True, "", "") for s, a, n in INTL]
    jobs += [(s, a, n, False, False, p, "") for s, a, n, p in COUNTRIES]
    jobs += [(s, a, n, True, False, "", "") for s, a, n, _ in OTHERS]
    jobs += [(s, a, n, False, False, DIV_PARENT, k) for s, a, n, k in DIVIDEND]
    dkinds = {s: k for s, _, _, k in DIVIDEND}
    kinds = {s: k for s, _, _, k in OTHERS}
    out, fails = [], 0
    m = load_macro()
    for idx, (s, a, n, other, intl, parent, kind) in enumerate(jobs, 1):
        print(f"[{idx}/{len(jobs)}] {s} {n}", flush=True)
        try:
            out.append(etf(s, a, n, other, intl, parent, kind, m["y10"]))
        except Exception as e:  # noqa: BLE001
            fails += 1
            print(f"  failed: {e}", file=sys.stderr)
            out.append({"sym": s, "alt": a, "sector": n, "price": None, "ema": None, "emaDist": None, "upside": None,
                        "pe": None, "roe": None, "yld": None, "expense": None, "score": None, "holdings": [],
                        "err": "ดึงข้อมูลไม่สำเร็จ", "other": other, "intl": intl, "parent": parent, "factors": []})
    if fails > len(jobs) // 2:
        sys.exit(f"too many failures ({fails}); keeping the previous data")

    value_stocks(out)
    sec_ref = median([r["pe"] for r in out if not r["other"] and not r["intl"] and not r["parent"]])
    ctry_ref = {reg: median([r["pe"] for r in out if r["parent"] and r["parent"] != DIV_PARENT and r["alt"] == reg]) for reg in ("พัฒนาแล้ว", "ตลาดเกิดใหม่")}
    for r in out:
        if r["other"]:
            r["factors"], r["val"] = macro_factors(r["sym"], kinds[r["sym"]], m, r.pop("chg1y", None))
            r["score"] = macro_total(r)
            r["err"] = NO_DATA if r["val"] is None else None
        elif r.get("price") is not None:
            ref = ctry_ref.get(r["alt"]) if r["parent"] and r["parent"] != DIV_PARENT else sec_ref
            r["peRef"] = ref
            if r["parent"] == DIV_PARENT and r.get("val") is not None and div_score(r) is not None:
                r["score"] = mix([(r["val"], W_DIV["val"]), (r.get("fund"), W_DIV["fund"]), (div_score(r), W_DIV["div"]), (row_ema(r), W_DIV["ema"])])
            else:
                r["score"] = total(r.get("val"), r)
    # Income funds borrow the valuation of what they hold (the app recomputes the final score the same way).
    by = {r["sym"]: r for r in out}
    for r in out:
        k = dkinds.get(r["sym"], "") if r["parent"] == DIV_PARENT else ""
        src = by.get(k.split(":", 1)[1]) if k.startswith("proxy:") else None
        if src and src.get("score") is not None and r.get("price") is not None:
            for f in ("pe", "peRef", "fund", "roe", "de", "margin", "growth", "growthMed", "upShare", "debtLabel", "debt", "ema", "emaDist", "emaW", "emaDistW", "dca", "stage", "factors", "val", "valParts", "warn", "err", "score"):
                r[f] = src.get(f)
    out.sort(key=lambda r: r["score"] if r["score"] is not None else -1, reverse=True)
    with open("funds.json", "w", encoding="utf-8") as f:
        json.dump({"rows": out, "at": int(time.time() * 1000)}, f, ensure_ascii=False)
    print(f"done: {len(out)} rows, {fails} failed")


if __name__ == "__main__":
    main()
