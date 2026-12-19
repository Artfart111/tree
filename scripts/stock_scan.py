"""Builds stocks.json: every S&P 500 stock grouped into Growth / Defensive / Value and scored.

Runs once a day on GitHub Actions. Score = P/E vs the group's median (35%) + fundamentals (35%, percentile
inside the group) + price vs EMA200 (30%), the same weights as the fund scanner.
"""
import io
import json
import math
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

W_PE, W_FUND, W_EMA = 0.35, 0.35, 0.30
DEFENSIVE_SECTORS = {"Consumer Staples", "Utilities", "Health Care"}
WIKI = "https://en.wikipedia.org/wiki/List_of_S%26P_500_companies"
UA = {"User-Agent": "Mozilla/5.0 (compatible; PortfolioTree/1.0; +https://github.com/Artfart111/tree)"}


def num(x):
    try:
        v = float(x)
    except (TypeError, ValueError):
        return None
    return None if math.isnan(v) or math.isinf(v) else v


def clamp01(x):
    return max(0.0, min(1.0, x))


def median(xs):
    v = sorted(x for x in xs if x is not None and x > 0)
    if not v:
        return None
    m = len(v) // 2
    return v[m] if len(v) % 2 else (v[m - 1] + v[m]) / 2


def ema200(c):
    if len(c) < 200:
        return None
    e = sum(c[:200]) / 200
    k = 2 / 201
    for v in c[200:]:
        e = v * k + e * (1 - k)
    return e


def pe_score(pe, ref):
    if pe is None or pe <= 0 or ref is None or ref <= 0:
        return None
    return clamp01((1.4 - pe / ref) / 0.8) * 100


def ema_score(d):
    return None if d is None else clamp01((10 - d * 100) / 25) * 100


def fund_raw(de, margin, growth, roe):
    parts = [p for p in (
        None if de is None else clamp01((2.0 - de) / 2.0),
        None if margin is None else clamp01(margin / 0.25),
        None if growth is None else clamp01((growth + 0.10) / 0.35),
        None if roe is None else clamp01(roe / 0.25),
    ) if p is not None]
    return sum(parts) / len(parts) * 100 if parts else None


def total(pe_s, fund, dist):
    parts = [(v, w) for v, w in ((pe_s, W_PE), (fund, W_FUND), (ema_score(dist), W_EMA)) if v is not None]
    w = sum(p[1] for p in parts)
    return sum(v * w_ for v, w_ in parts) / w if w > 0 else None


def percentiles(values):
    """0..1 rank of each value among the non-None ones (None stays None)."""
    ok = sorted(v for v in values if v is not None)
    n = len(ok)
    out = []
    for v in values:
        if v is None or n == 0:
            out.append(None)
        elif n == 1:
            out.append(0.5)
        else:
            lo = sum(1 for x in ok if x < v)
            eq = sum(1 for x in ok if x == v)
            out.append((lo + (eq - 1) / 2) / (n - 1))
    return out


def mean(xs):
    xs = [x for x in xs if x is not None]
    return sum(xs) / len(xs) if xs else None


# ---------- constituents ----------
def constituents():
    try:
        req = urllib.request.Request(WIKI, headers=UA)
        html = urllib.request.urlopen(req, timeout=60).read().decode("utf-8", "replace")
        import pandas as pd
        t = pd.read_html(io.StringIO(html))[0]
        rows = []
        for _, r in t.iterrows():
            sym = str(r["Symbol"]).strip().replace(".", "-")
            rows.append({"sym": sym, "name": str(r["Security"]).strip(), "sector": str(r["GICS Sector"]).strip(),
                         "industry": str(r["GICS Sub-Industry"]).strip()})
        if len(rows) < 450:
            raise RuntimeError(f"only {len(rows)} rows")
        return rows
    except Exception as e:  # noqa: BLE001
        print(f"wikipedia failed: {e}; trying the previous stocks.json", file=sys.stderr)
        url = "https://raw.githubusercontent.com/Artfart111/tree/fund-data/stocks.json"
        old = json.loads(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60).read())
        return [{"sym": r["sym"], "name": r["name"], "sector": r["sector"], "industry": r["industry"]} for r in old["rows"]]


# ---------- Yahoo ----------
def batch_closes(syms, period, interval):
    import yfinance as yf
    res = {}
    for i in range(0, len(syms), 100):
        chunk = syms[i:i + 100]
        for attempt in range(3):
            try:
                df = yf.download(chunk, period=period, interval=interval, auto_adjust=False,
                                 group_by="ticker", progress=False, threads=True)
                for s in chunk:
                    try:
                        c = [num(v) for v in df[s]["Close"].tolist()]
                        c = [v for v in c if v is not None]
                        if c:
                            res[s] = c
                    except Exception:  # noqa: BLE001
                        pass
                break
            except Exception as e:  # noqa: BLE001
                print(f"  download {interval} chunk {i}: {e}", file=sys.stderr)
                time.sleep(5 * (attempt + 1))
    return res


def get_info(sym):
    import yfinance as yf
    for attempt in range(4):
        try:
            i = yf.Ticker(sym).info
            if i and (i.get("currentPrice") or i.get("regularMarketPrice") or i.get("trailingPE") is not None):
                return i
        except Exception as e:  # noqa: BLE001
            if attempt == 3:
                print(f"  info {sym}: {e}", file=sys.stderr)
        time.sleep(1.5 * (attempt + 1))
    return {}


# ---------- classification + scoring ----------
def classify(rows):
    """Defensive by sector; the rest Growth vs Value by percentile of growth and value metrics."""
    pool = [r for r in rows if r["sector"] not in DEFENSIVE_SECTORS]
    pr = {k: percentiles([r.get(k) for r in pool]) for k in ("revG", "growth", "pe", "pb", "yld")}
    for n, r in enumerate(pool):
        # P/E and P/B only count when positive (negative = losses, no value signal)
        g = mean([pr["revG"][n], pr["growth"][n], pr["pe"][n] if (r.get("pe") or 0) > 0 else None])
        v = mean([
            None if pr["pe"][n] is None or (r.get("pe") or 0) <= 0 else 1 - pr["pe"][n],
            None if pr["pb"][n] is None or (r.get("pb") or 0) <= 0 else 1 - pr["pb"][n],
            pr["yld"][n],
        ])
        r["gIdx"], r["vIdx"] = g, v
        if g is None and v is None:
            r["group"] = "Value"
        elif v is None:
            r["group"] = "Growth"
        elif g is None:
            r["group"] = "Value"
        else:
            r["group"] = "Growth" if g >= v else "Value"
    for r in rows:
        if r["sector"] in DEFENSIVE_SECTORS:
            r["group"] = "Defensive"
            r["gIdx"] = r["vIdx"] = None


def reason(r):
    def pct(x):
        return "-" if x is None else f"{x * 100:+.0f}%"
    if r["group"] == "Defensive":
        return f"หมวด {r['sector']} จัดเป็น Defensive"
    bits = []
    if r.get("revG") is not None:
        bits.append(f"รายได้โต {pct(r['revG'])}")
    if r.get("growth") is not None:
        bits.append(f"กำไรโต {pct(r['growth'])}")
    if r.get("pe") is not None and r["pe"] > 0:
        bits.append(f"P/E {r['pe']:.1f}")
    if r.get("pb") is not None and r["pb"] > 0:
        bits.append(f"P/B {r['pb']:.1f}")
    if r.get("yld"):
        bits.append(f"ปันผล {r['yld'] * 100:.1f}%")
    why = "เน้นการเติบโตมากกว่าความถูก" if r["group"] == "Growth" else "เน้นความถูก/ปันผลมากกว่าการเติบโต"
    return " · ".join(bits + [why]) if bits else "ข้อมูลน้อย จัดเป็น Value"


def score_groups(rows):
    for grp in ("Growth", "Defensive", "Value"):
        g = [r for r in rows if r["group"] == grp and r.get("price") is not None]
        ref = median([r.get("pe") for r in g])
        raw = [fund_raw(r.get("de"), r.get("margin"), r.get("growth"), r.get("roe")) for r in g]
        pct = percentiles(raw)
        for r, p in zip(g, pct):
            r["peRef"] = ref
            r["fund"] = None if p is None else p * 100
            r["peS"] = pe_score(r.get("pe"), ref)
            r["score"] = total(r["peS"], r["fund"], r.get("emaDist"))
            r["scoreW"] = total(r["peS"], r["fund"], r.get("emaDistW"))


def main():
    base = constituents()
    syms = [r["sym"] for r in base]
    print(f"{len(syms)} stocks", flush=True)
    daily = batch_closes(syms, "2y", "1d")
    weekly = batch_closes(syms, "6y", "1wk")
    print(f"prices: daily {len(daily)}, weekly {len(weekly)}", flush=True)

    def one(r):
        i = get_info(r["sym"])
        c, w = daily.get(r["sym"], []), weekly.get(r["sym"], [])
        price = c[-1] if c else num(i.get("currentPrice")) or num(i.get("regularMarketPrice"))
        e, ew = ema200(c), ema200(w)
        de = num(i.get("debtToEquity"))
        de = None if de is None or r["sector"] == "Financials" else de / 100
        target = num(i.get("targetMeanPrice"))
        yld = num(i.get("dividendYield"))
        if yld is not None and yld > 1:  # some Yahoo responses give percent instead of a fraction
            yld /= 100
        r.update({
            "price": price, "ema": e, "emaW": ew,
            "emaDist": price / e - 1 if price and e else None,
            "emaDistW": price / ew - 1 if price and ew else None,
            "pe": num(i.get("trailingPE")) or num(i.get("forwardPE")),
            "pb": num(i.get("priceToBook")), "roe": num(i.get("returnOnEquity")), "de": de,
            "margin": num(i.get("profitMargins")), "growth": num(i.get("earningsGrowth")),
            "revG": num(i.get("revenueGrowth")), "yld": yld, "beta": num(i.get("beta")),
            "mcap": num(i.get("marketCap")),
            "upside": target / price - 1 if target and price else None,
        })
        return r

    with ThreadPoolExecutor(max_workers=6) as ex:
        rows = list(ex.map(one, base))
    ok = sum(1 for r in rows if r.get("price") is not None)
    print(f"got prices for {ok}/{len(rows)}", flush=True)
    if ok < len(rows) * 0.8:
        sys.exit(f"too many failures ({len(rows) - ok}); keeping the previous data")

    classify(rows)
    score_groups(rows)
    for r in rows:
        r["why"] = reason(r)
        r.pop("gIdx", None)
        r.pop("vIdx", None)
    rows.sort(key=lambda r: r["score"] if r.get("score") is not None else -1, reverse=True)
    with open("stocks.json", "w", encoding="utf-8") as f:
        json.dump({"rows": rows, "at": int(time.time() * 1000)}, f, ensure_ascii=False)
    cnt = {g: sum(1 for r in rows if r["group"] == g) for g in ("Growth", "Defensive", "Value")}
    print(f"done: {len(rows)} rows {cnt}")


if __name__ == "__main__":
    main()
