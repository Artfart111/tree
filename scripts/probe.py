import io,time,collections,requests,yfinance as yf,pandas as pd
H={"User-Agent":"Mozilla/5.0"}
for u in ("https://www.nasdaqtrader.com/dynamic/SymDir/nasdaqtraded.txt","ftp://ftp.nasdaqtrader.com/symboldirectory/nasdaqtraded.txt"):
    try:
        if u.startswith("ftp"):
            import urllib.request; t=urllib.request.urlopen(u,timeout=60).read().decode()
        else: t=requests.get(u,headers=H,timeout=60).text
        d=pd.read_csv(io.StringIO(t),sep="|",keep_default_na=False); d=d[(d["ETF"]=="Y")&(d["Test Issue"]=="N")]; print("ZZ listed",len(d)); break
    except Exception as e: print("ZZ list fail",u,repr(e)[:200])
S=[x.replace("."," -".strip()) for x in d["Symbol"] if x]
names=dict(zip(d["Symbol"],d["Security Name"]))
etn=[s for s in names if "ETN" in names[s] or "Exchange Traded Note" in names[s]]; print("ZZ etn",len(etn))
import re
lev=[s for s in names if re.search(r"\b[-+]?[1-4](\.\d+)?[xX]\b|Ultra|Leverag|Inverse|Bear|\bShort\b(?!.*(Term|Duration|Maturity))",names[s])]; print("ZZ leveraged/inverse by name",len(lev))
# Yahoo's own count
Y=yf.data.YfData()
def scr(ops,size=1):
    b={"size":size,"offset":0,"sortField":"fundnetassets","sortType":"DESC","quoteType":"ETF","query":{"operator":"AND","operands":ops},"userId":"","userIdType":"guid"}
    r=Y.post("https://query1.finance.yahoo.com/v1/finance/screener",body=b,params={"corsDomain":"finance.yahoo.com","formatted":"false","lang":"en-US","region":"US"}); j=r.json(); return j["finance"]["result"][0]["total"] if j["finance"].get("result") else str(j)[:300]
eq={"operator":"EQ","operands":["region","us"]}
for n,o in [("all",[eq])]+[(f">={m}M",[eq,{"operator":"GT","operands":["fundnetassets",m*1e6]}]) for m in (10,50,100,500,1000,5000,10000)]:
    try: print("ZZ yahoo",n,scr(o if len(o)>1 else o+[{"operator":"GT","operands":["intradayprice",0]}]))
    except Exception as e: print("ZZ yahoo",n,repr(e)[:200])
t0=time.time(); weeks={}; vol={}; stages=collections.Counter()
for i in range(0,len(S),200):
    try: x=yf.download(S[i:i+200],period="10y",interval="1wk",group_by="ticker",threads=True,progress=False,auto_adjust=True)
    except Exception as e: print("ZZ dl",i,repr(e)[:100]); continue
    for s in S[i:i+200]:
        try:
            y=x[s].dropna(subset=["Close"])
            if len(y): weeks[s]=len(y); vol[s]=float((y["Close"]*y["Volume"]).tail(13).mean()/5)
        except Exception: pass
print("ZZ got",len(weeks),"of",len(S),"secs",round(time.time()-t0))
L=set(lev)
for k in (0,1e5,1e6,5e6,2e7):
    a=[s for s in weeks if vol[s]>=k]; b=[s for s in a if weeks[s]>=200]; c=[s for s in b if s not in L]
    print("ZZ $/day>=",int(k),"all",len(a),"200w+",len(b),"200w+ no lev",len(c))
print("ZZ spot",{s:(weeks.get(s),round(vol.get(s,0)/1e6,1)) for s in ("VOO","GPIX","SPYI","DIVO","JEPQ","XLE","SOXX","TQQQ")})
