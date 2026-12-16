"""Builds funds.json for the app's fund scanner (same format and scoring as Funds.kt).

Runs on GitHub Actions every 12 hours; the app downloads the result so it opens with fresh data
instead of scanning Yahoo Finance itself. Keep the formulas here in step with FundScore in Funds.kt.
"""
import json
import math
import sys
import time
import urllib.request
from datetime import date, timedelta

import yfinance as yf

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
OTHERS = [
    ("IBIT", "BTC-USD", "บิตคอยน์", "btc"), ("GLD", "IAU", "ทองคำ", "gold"),
    ("TLT", "IEF", "พันธบัตรรัฐบาลสหรัฐฯ ระยะยาว", "bond"), ("BND", "AGG", "พันธบัตรรวมสหรัฐฯ", "bond"),
]

# Thailand uses the SET50 stocks instead of the THD ETF. Update when SET revises the index (Jan 1 / Jul 1).
SET50_STOCKS = [x + ".BK" for x in "DELTA ADVANC GULF AOT PTT CPALL PTTEP KBANK".split()]  # 8 largest SET50 by market value (approximate)
SET50_INDEX = ["^SET50.BK", "^SET.BK"]

W_PE, W_FUND, W_EMA = 0.35, 0.35, 0.30


# Dividend & income group (after bitcoin/gold/bonds in the app). Not part of the 11-sector ranking.
DIV_PARENT = "DIV"
DIVIDEND = [
    ("SCHD", "ปันผลสหรัฐฯ", "ปันผลคุณภาพ สหรัฐฯ", ""),
    ("VYM", "ปันผลสหรัฐฯ", "ปันผลสูง สหรัฐฯ", ""),
    ("VIG", "ปันผลสหรัฐฯ", "ปันผลเติบโต สหรัฐฯ", ""),
    ("HDV", "ปันผลสหรัฐฯ", "ปันผลสูงคุณภาพ สหรัฐฯ", ""),
    ("SCHY", "ปันผลต่างประเทศ", "ปันผลคุณภาพ ต่างประเทศ", ""),
    ("VNQ", "ปันผลอสังหาฯ", "อสังหาฯ (REIT)", ""),
    ("GPIQ", "Income", "เทคโนโลยี + ออปชันรับรายได้", "proxy:QQQ"),
    ("IAUI", "Income", "ทอง + ออปชันรับรายได้", "proxy:GLD"),
    ("QQQ", "อ้างอิง", "Nasdaq-100 (วัดความถูกแพงของ GPIQ)", "ref"),
]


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


def pe_score(pe, ref):
    if pe is None or pe <= 0 or ref is None or ref <= 0:
        return None
    return clamp01((1.4 - pe / ref) / 0.8) * 100


def ema_score(d):
    return None if d is None else clamp01((10 - d * 100) / 25) * 100


def fund_score(de, margin, growth, roe):
    parts = [p for p in (
        None if de is None else clamp01((2.0 - de) / 2.0),
        None if margin is None else clamp01(margin / 0.25),
        None if growth is None else clamp01((growth + 0.10) / 0.35),
        None if roe is None else clamp01(roe / 0.25),
    ) if p is not None]
    return sum(parts) / len(parts) * 100 if parts else None


def total(pe_s, dist, fund):
    parts = [(v, w) for v, w in ((pe_s, W_PE), (fund, W_FUND), (ema_score(dist), W_EMA)) if v is not None]
    w = sum(p[1] for p in parts)
    return sum(v * w_ for v, w_ in parts) / w if w > 0 else None


def closes(sym, period="2y", interval="1d"):
    for attempt in range(3):
        try:
            h = yf.Ticker(sym).history(period=period, interval=interval, auto_adjust=False)
            c = [num(v) for v in h["Close"].tolist()]
            c = [v for v in c if v is not None]
            if c:
                return c
        except Exception as e:  # noqa: BLE001
            print(f"  history {sym}: {e}", file=sys.stderr)
        time.sleep(2 * (attempt + 1))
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


def stock(sym, name, weight):
    c = closes(sym)
    price = c[-1] if c else None
    e = ema200(c)
    dist = price / e - 1 if price and e else None
    wk = closes(sym, "10y", "1wk")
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
    margin = num(i.get("profitMargins"))
    growth = num(i.get("earningsGrowth"))
    f = fund_score(de, margin, growth, roe)
    return {"sym": sym, "name": name or sym, "weight": weight, "price": price, "target": target, "upside": up,
            "emaDist": dist, "pe": pe, "roe": roe, "score": None, "de": de, "margin": margin, "growth": growth, "fund": f, "emaDistW": dist_w}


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


def etf(sym, alt, sector, other=False, intl=False, parent="", kind=""):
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
    ema_w = ema200(closes(idx, "10y", "1wk"))
    dist_w = price / ema_w - 1 if ema_w else None
    i = info(idx)
    yld = num(i.get("yield"))
    exp = num(i.get("netExpenseRatio"))
    exp = exp / 100 if exp is not None else None
    holdings = []
    if sym == "SET50":
        for s_ in SET50_STOCKS:
            holdings.append(stock(s_, s_.replace(".BK", ""), 0.0))
    elif not other and not kind.startswith("proxy:"):
        try:
            th = yf.Ticker(sym).funds_data.top_holdings
            for s, row in list(th.iterrows())[:10]:
                holdings.append(stock(str(s), str(row.get("Name", s)), num(row.get("Holding Percent")) or 0.0))
        except Exception as ex:  # noqa: BLE001
            print(f"  holdings {sym}: {ex}", file=sys.stderr)
    ref = median([h["pe"] for h in holdings])
    for h in holdings:
        h["score"] = total(pe_score(h["pe"], ref), h["emaDist"], h["fund"])
    holdings.sort(key=lambda h: h["score"] if h["score"] is not None else -1, reverse=True)
    fund = weighted(holdings, "fund")
    return {
        "sym": sym, "alt": alt, "sector": sector, "price": price, "ema": e, "emaDist": dist,
        "upside": weighted(holdings, "upside"), "pe": pe_agg(holdings), "roe": weighted(holdings, "roe"),
        "yld": yld, "expense": exp, "score": total(None, dist, fund), "holdings": holdings,
        "err": "ดึงรายชื่อหุ้นในกองไม่ได้ คะแนนใช้ EMA200 อย่างเดียว" if not holdings and not other and not kind.startswith("proxy:") else None,
        "other": other, "de": weighted(holdings, "de"), "margin": weighted(holdings, "margin"),
        "growth": weighted(holdings, "growth"), "fund": fund, "peRef": None, "factors": [],
        "intl": intl, "parent": parent, "emaW": ema_w, "emaDistW": dist_w,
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


def pct(x):
    return "–" if x is None else f"{x:.2f}%"


def macro_factors(kind, m):
    def fail(key):
        return " · ดึงไม่สำเร็จ: " + m["err"].get(key, "ข้อมูลไม่พอ")

    out = []
    if kind == "bond":
        s = clamp01((m["y10"] / m["y10avg"] - 0.8) / 0.4) * 100 if m["y10"] and m["y10avg"] else None
        out.append(("Yield 10 ปี เทียบค่าเฉลี่ย 5 ปี", f"{pct(m['y10'])} (เฉลี่ย {pct(m['y10avg'])})", s, 0.5,
                    "yield สูงกว่าค่าเฉลี่ย = ราคาพันธบัตรถูก" + ("" if s is not None else fail("y10"))))
        s = None if m["real"] is None else clamp01(m["real"] / 2.5) * 100
        out.append(("ดอกเบี้ยแท้จริง 10 ปี (หักเงินเฟ้อ)", pct(m["real"]), s, 0.2,
                    "ยิ่งสูงยิ่งคุ้มที่จะถือ (2.5% ขึ้นไป = เต็ม)" + ("" if s is not None else fail("real"))))
    elif kind == "gold":
        s = None if m["real"] is None else clamp01((2.5 - m["real"]) / 2.5) * 100
        out.append(("ดอกเบี้ยแท้จริง 10 ปี (TIPS)", pct(m["real"]), s, 0.4,
                    "ต่ำ = หนุนทองคำ (0% หรือต่ำกว่า = เต็ม)" + ("" if s is not None else fail("real"))))
        s = clamp01((1.1 - m["dxy"] / m["dxyavg"]) / 0.2) * 100 if m["dxy"] and m["dxyavg"] else None
        val = "–" if m["dxy"] is None else f"{m['dxy']:.1f}"
        avg = "–" if m["dxyavg"] is None else f"{m['dxyavg']:.1f}"
        out.append(("ดัชนีดอลลาร์เทียบค่าเฉลี่ย 5 ปี", f"{val} (เฉลี่ย {avg})", s, 0.3,
                    "ดอลลาร์อ่อนกว่าค่าเฉลี่ย = หนุนทองคำ" + ("" if s is not None else fail("dxy"))))
    elif kind == "btc":
        mult = m["btc"] / m["btc200w"] if m["btc"] and m["btc200w"] else None
        dd = m["btc"] / m["btchigh"] - 1 if m["btc"] and m["btchigh"] else None
        s = None if mult is None else clamp01((3.0 - mult) / 2.0) * 100
        out.append(("ราคาเทียบเส้นเฉลี่ย 200 สัปดาห์", "–" if mult is None else f"{mult:.2f} เท่า", s, 0.5,
                    "1 เท่าหรือต่ำกว่า = ถูกมากในอดีต · 3 เท่าขึ้นไป = แพง" + ("" if s is not None else fail("btc"))))
        s = None if dd is None else clamp01(-dd / 0.6) * 100
        out.append(("ห่างจากจุดสูงสุดเดิม", "–" if dd is None else f"{dd * 100:.1f}%", s, 0.2,
                    "ลงจากยอด 60% ขึ้นไป = เต็ม" + ("" if s is not None else fail("btc"))))
    return [{"label": a, "value": b, "score": c, "weight": d, "hint": e} for a, b, c, d, e in out]


def load_macro():
    m = {"err": {}}

    def safe(key, f):
        try:
            return f()
        except Exception as e:  # noqa: BLE001
            m["err"][key] = str(e)[:80]
            return None

    tnx = safe("y10", lambda: [v / 10 if v > 20 else v for v in closes("^TNX", "5y", "1wk")]) or []
    dxy = safe("dxy", lambda: closes("DX-Y.NYB", "5y", "1wk")) or []
    btc = safe("btc", lambda: closes("BTC-USD", "10y", "1wk")) or []
    m.update({
        "y10": tnx[-1] if tnx else None, "y10avg": sum(tnx) / len(tnx) if tnx else None,
        "real": safe("real", lambda: fred("DFII10")),
        "dxy": dxy[-1] if dxy else None, "dxyavg": sum(dxy) / len(dxy) if dxy else None,
        "btc": btc[-1] if btc else None,
        "btc200w": sum(btc[-200:]) / 200 if len(btc) >= 200 else None,
        "btchigh": max(btc) if btc else None,
    })
    return m


def main():
    jobs = [(s, a, n, False, False, "", "") for s, a, n in SECTORS]
    jobs += [(s, a, n, False, True, "", "") for s, a, n in INTL]
    jobs += [(s, a, n, False, False, p, "") for s, a, n, p in COUNTRIES]
    jobs += [(s, a, n, True, False, "", "") for s, a, n, _ in OTHERS]
    jobs += [(s, a, n, False, False, DIV_PARENT, k) for s, a, n, k in DIVIDEND]
    dkinds = {s: k for s, _, _, k in DIVIDEND}
    kinds = {s: k for s, _, _, k in OTHERS}
    out, fails = [], 0
    for idx, (s, a, n, other, intl, parent, kind) in enumerate(jobs, 1):
        print(f"[{idx}/{len(jobs)}] {s} {n}", flush=True)
        try:
            out.append(etf(s, a, n, other, intl, parent, kind))
        except Exception as e:  # noqa: BLE001
            fails += 1
            print(f"  failed: {e}", file=sys.stderr)
            out.append({"sym": s, "alt": a, "sector": n, "price": None, "ema": None, "emaDist": None, "upside": None,
                        "pe": None, "roe": None, "yld": None, "expense": None, "score": None, "holdings": [],
                        "err": "ดึงข้อมูลไม่สำเร็จ", "other": other, "intl": intl, "parent": parent, "factors": []})
    if fails > len(jobs) // 2:
        sys.exit(f"too many failures ({fails}); keeping the previous data")

    sec_ref = median([r["pe"] for r in out if not r["other"] and not r["intl"] and not r["parent"]])
    ctry_ref = {reg: median([r["pe"] for r in out if r["parent"] and r["parent"] != DIV_PARENT and r["alt"] == reg]) for reg in ("พัฒนาแล้ว", "ตลาดเกิดใหม่")}
    m = load_macro()
    for r in out:
        if r["other"]:
            r["factors"] = macro_factors(kinds[r["sym"]], m)
            parts = [(f["score"], f["weight"]) for f in r["factors"] if f["score"] is not None]
            es = ema_score(r["emaDist"])
            if es is not None:
                parts.append((es, W_EMA))
            w = sum(p[1] for p in parts)
            r["score"] = sum(v * w_ for v, w_ in parts) / w if w > 0 else None
        elif r.get("price") is not None:
            ref = ctry_ref.get(r["alt"]) if r["parent"] and r["parent"] != DIV_PARENT else sec_ref
            r["peRef"] = ref
            r["score"] = total(pe_score(r["pe"], ref), r["emaDist"], r.get("fund"))
    # Income funds borrow the valuation of what they hold (the app recomputes the final score the same way).
    by = {r["sym"]: r for r in out}
    for r in out:
        k = dkinds.get(r["sym"], "") if r["parent"] == DIV_PARENT else ""
        src = by.get(k.split(":", 1)[1]) if k.startswith("proxy:") else None
        if src and src.get("score") is not None and r.get("price") is not None:
            for f in ("pe", "peRef", "fund", "roe", "de", "margin", "growth", "ema", "emaDist", "emaW", "emaDistW", "factors", "score"):
                r[f] = src.get(f)
            r["err"] = "คะแนนความถูกแพงอ้างอิง " + src["sym"]
    out.sort(key=lambda r: r["score"] if r["score"] is not None else -1, reverse=True)
    with open("funds.json", "w", encoding="utf-8") as f:
        json.dump({"rows": out, "at": int(time.time() * 1000)}, f, ensure_ascii=False)
    print(f"done: {len(out)} rows, {fails} failed")


if __name__ == "__main__":
    main()
