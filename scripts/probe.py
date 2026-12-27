"""Temporary: which free fields exist for the new valuation measures. Removed before merging."""
import json, time, urllib.request, warnings
import yfinance as yf
warnings.filterwarnings("ignore")
out = {"etf": {}, "stock": {}, "macro": {}}
ETFS = "XLK XLC XLY XLP XLE XLF XLV XLI XLB XLRE XLU VEA VWO EWJ EWU EWC EWG EWQ EWL EWA EWS MCHI INDA EWT EWY EWZ EWW EWM SCHD VYMI VNQ QQQ VGT VOX VCR VDC VDE VFH VHT VIS VAW VPU".split()
for s in ETFS:
    try:
        t = yf.Ticker(s); eh = t.funds_data.equity_holdings; i = t.info
        d = t.dividends
        out["etf"][s] = {"eh": json.loads(eh.to_json()), "trailingPE": i.get("trailingPE"), "yield": i.get("yield"), "pb": i.get("priceToBook"),
                         "ndiv": len(d), "div0": str(d.index[0])[:10] if len(d) else None}
    except Exception as e: out["etf"][s] = {"err": str(e)[:120]}
KEYS = "sector industry trailingPE forwardPE priceToBook operatingCashflow freeCashflow marketCap enterpriseToEbitda trailingEps forwardEps currency financialCurrency returnOnEquity debtToEquity profitMargins earningsGrowth dividendYield fiveYearAvgDividendYield".split()
for s in "JPM GS BRK-B V PLD WELL AMT XOM VLO NEE MRK AAPL NVDA TSLA APD 7203.T 005930.KS 0700.HK HDFCBANK.NS PTT.BK KBANK.BK NESN.SW".split():
    r = {}
    try:
        t = yf.Ticker(s); i = t.info; r["info"] = {k: i.get(k) for k in KEYS}
    except Exception as e: r["err"] = str(e)[:120]
    try:
        ed = t.get_earnings_dates(limit=60); q = ed["Reported EPS"].dropna()
        r["eps"] = [(str(a)[:10], float(b)) for a, b in q.items()]
    except Exception as e: r["epsErr"] = str(e)[:160]
    try:
        inc = t.income_stmt; row = inc.loc["Diluted EPS"].dropna(); r["annualEps"] = [(str(a)[:10], float(b)) for a, b in row.items()]
    except Exception as e: r["annErr"] = str(e)[:120]
    out["stock"][s] = r
def get(u, n=400):
    try:
        q = urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}); b = urllib.request.urlopen(q, timeout=60).read().decode(); return {"len": len(b), "head": b[:n], "tail": b[-200:]}
    except Exception as e: return {"err": str(e)[:160]}
y = time.gmtime().tm_year
M = out["macro"]
M["fred_real"] = get("https://fred.stlouisfed.org/graph/fredgraph.csv?id=DFII10&cosd=2026-11-15")
M["treasury_real"] = get(f"https://home.treasury.gov/resource-center/data-chart-center/interest-rates/daily-treasury-rates.csv/{y}/all?type=daily_treasury_real_yield_curve&field_tdr_date_value={y}&page&_format=csv")
M["bls_cpi"] = get(f"https://api.bls.gov/publicAPI/v2/timeseries/data/CUUR0000SA0?startyear={y-9}&endyear={y}")
for s, p in (("^TNX", "10y"), ("^TYX", "10y"), ("^FVX", "10y"), ("GC=F", "max"), ("BTC-USD", "max"), ("DX-Y.NYB", "10y")):
    try:
        c = yf.Ticker(s).history(period=p, interval="1mo")["Close"].dropna(); M[s] = [len(c), str(c.index[0])[:10], float(c.iloc[0]), float(c.iloc[-1])]
    except Exception as e: M[s] = str(e)[:120]
json.dump(out, open("probe.json", "w"), indent=1, default=str)
