import urllib.request,io,re,json,yfinance as yf
UA={"User-Agent":"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0 Safari/537.36","Accept":"*/*"}
def get(u):
    r=urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=40); return r.read()
def t(n,u,show=None):
    try:
        b=get(u); print("SRC",n,"OK",len(b),b[:4]); 
        if show: show(b)
    except Exception as e: print("SRC",n,"FAIL",repr(e)[:140])
for s in ("XLK","SCHD","VWO","EWJ","QQQ"):
    h=yf.Ticker(s).funds_data.top_holdings; print("YAHOO",s,len(h))
import pandas as pd
def ssga(b):
    x=pd.read_excel(io.BytesIO(b),header=None); i=next(k for k in range(12) if "Ticker" in [str(v) for v in x.iloc[k]]); print("   rows",len(x)-i-1,"asof",[str(v) for v in x.iloc[2]][:2]); print(x.iloc[i:i+4].to_string()[:500])
for s in ("xlk","xlc","xly","xlp","xle","xlf","xlv","xli","xlb","xlre","xlu"):
    t("SSGA "+s,f"https://www.ssga.com/us/en/intermediary/library-content/products/fund-data/etfs/us/holdings-daily-us-en-{s}.xlsx",ssga if s in("xlk","xlre") else (lambda b:print("   rows",len(pd.read_excel(io.BytesIO(b),header=None)))))
ish={"EWJ":("239665","ishares-msci-japan-etf"),"EWU":("239690","ishares-msci-united-kingdom-etf"),"HDV":("239563","ishares-core-high-dividend-etf"),"INDA":("239659","ishares-msci-india-etf"),"MCHI":("239619","ishares-msci-china-etf")}
for s,(i,n) in ish.items():
    t("ISHARES "+s,f"https://www.ishares.com/us/products/{i}/{n}/1467271812596.ajax?fileType=csv&fileName={s}_holdings&dataType=fund",lambda b:print("   ",len(b.splitlines()),b.decode(errors="replace").splitlines()[9:12]))
for s in ("VEA","VWO","VYM","VIG","VYMI","VNQ"):
    t("VANGUARD "+s,f"https://investor.vanguard.com/investment-products/etfs/profile/api/{s}/portfolio-holding/stock?start=1&count=20",lambda b:print("   ",b[:400]))
t("SCHWAB SCHD","https://www.schwabassetmanagement.com/sites/g/files/eyrktu361/files/product_files/SCHD/SCHD_FundHoldings.CSV",lambda b:print("   ",b[:300]))
t("SCHWAB page","https://www.schwabassetmanagement.com/allholdings/SCHD",lambda b:print("   ",len(re.findall(b"<tr",b))))
t("INVESCO QQQ","https://dng-api.invesco.com/cache/v1/accounts/en_US/shareclasses/QQQ/holdings/fund?idType=ticker&interval=monthly&productType=ETF",lambda b:print("   ",b[:300]))
for s in ("xlk","schd","ewj","vwo","ewu","vnq"):
    t("STOCKANALYSIS "+s,f"https://stockanalysis.com/etf/{s}/holdings/",lambda b:print("   rows",len(re.findall(b"<tr",b))))
