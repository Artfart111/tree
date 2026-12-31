"""Builds market.json: Stage and DCA Zone of every US-listed ETF that trades enough and has enough history.

Prices only, no scores. The list of funds comes from the exchange each run, so new and closed funds take care of themselves.
"""
import io
import json
import re
import sys
import time
import urllib.request

import pandas as pd
import yfinance as yf

import stage as stages
from fund_scan import dca_zone

LIST_URL = "https://www.nasdaqtrader.com/dynamic/SymDir/nasdaqtraded.txt"
MIN_TRADED = 5e6    # dollars a day, average of 13 weeks
MIN_SWING = 0.025   # yearly volatility; below it is a place to park cash, where a Stage means nothing
GEARED = re.compile(r"\b[-+]?[1-4](\.\d+)?[xX]\b|Ultra(?!.?Short.?(Term|Duration|Maturity|Bond|Income))|Leverag|Inverse|Bear|\bShort\b(?!.*(Term|Duration|Maturity))")


def listed():
    req = urllib.request.Request(LIST_URL, headers={"User-Agent": "Mozilla/5.0"})
    text = urllib.request.urlopen(req, timeout=60).read().decode()
    d = pd.read_csv(io.StringIO(text), sep="|", keep_default_na=False)
    d = d[(d["ETF"] == "Y") & (d["Test Issue"] == "N")]
    return {s: n.strip() for s, n in zip(d["Symbol"], d["Security Name"]) if re.fullmatch(r"[A-Z]+", s) and not GEARED.search(n)}


def row(sym, name, y):
    """(traded a day, the app's row), or None when the fund does not qualify."""
    if len(y) < stages.MIN_WEEKS:
        return None
    traded = float((y["Close"] * y["Volume"]).tail(13).mean() / 5)
    if traded < MIN_TRADED or float(y["Close"].pct_change().tail(156).std()) * 52 ** 0.5 < MIN_SWING:
        return None
    bars = stages.fold_live(list(y.index), [(float(a), float(b), float(c)) for a, b, c in zip(y["High"], y["Low"], y["Close"])])
    n = stages.stage(bars)
    return (traded, [sym, name[:80], round(bars[-1][2], 2), n, dca_zone(bars)]) if n else None


def main():
    names = listed()
    syms, out, missing = sorted(names), [], 0
    for i in range(0, len(syms), 200):
        part = syms[i:i + 200]
        x = yf.download(part, period="max", interval="1wk", group_by="ticker", threads=True, progress=False, auto_adjust=False)
        for s in part:
            try:
                y = x[s].dropna(subset=["High", "Low", "Close"])
                missing += not len(y)
                r = row(s, names[s], y)
                if r:
                    out.append(r)
            except Exception as e:  # noqa: BLE001
                missing += 1
                print(f"  {s}: {e}", file=sys.stderr)
    # a broken download must not replace good data with a short list
    if len(out) < 400 or missing > len(syms) * 0.1:
        sys.exit(f"only {len(out)} funds, {missing} of {len(syms)} missing; keeping the previous data")
    out.sort(key=lambda r: -r[0])
    with open("market.json", "w", encoding="utf-8") as f:
        json.dump({"at": int(time.time() * 1000), "rows": [r for _, r in out]}, f, ensure_ascii=False, separators=(",", ":"))
    count = {n: sum(r[3] == n for _, r in out) for n in (1, 2, 3, 4)}
    print(f"market: {len(out)} funds, stages {count}, dca {sum(r[4] for _, r in out)}, missing {missing}")
    print("market stage 1:", [(r[0], r[1]) for _, r in out if r[3] == 1])


if __name__ == "__main__":
    main()
