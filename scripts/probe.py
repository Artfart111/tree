import math, warnings, json, urllib.request, io, time, datetime
import yfinance as yf, pandas as pd
warnings.filterwarnings("ignore")
UA={"User-Agent":"Mozilla/5.0"}
def get(u,t=40): return urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=t).read()
def mk(t): return t.year*12+t.month-1
def h(s,adj=False,iv="1mo"):
    for _ in range(3):
        x=yf.Ticker(s).history(period="max",interval=iv,auto_adjust=adj)["Close"].dropna()
        if len(x): return {mk(t):float(v) for t,v in x.items()}
        time.sleep(3)
    return {}
def safe(n,f):
    try:
        r=f(); print("data",n,len(r),"last",list(r.items())[-1] if r else None); return r
    except Exception as e: print("data",n,"FAILED",repr(e)[:150]); return {}
def fred(i):
    o={}
    for l in get(f"https://fred.stlouisfed.org/graph/fredgraph.csv?id={i}",25).decode().split("\n")[1:]:
        p=l.strip().split(",")
        if len(p)==2 and p[1] not in("","."): o[int(p[0][:4])*12+int(p[0][5:7])-1]=float(p[1])
    return o
def cpi():
    o={}
    for a in range(1950,2027,10):
        d=json.loads(get(f"https://api.bls.gov/publicAPI/v2/timeseries/data/CUUR0000SA0?startyear={a}&endyear={min(a+9,2026)}"))
        for r in d["Results"]["series"][0]["data"]:
            if r["period"]!="M13" and r["value"] not in("-",""): o[int(r["year"])*12+int(r["period"][1:])-1]=float(r["value"])
    return dict(sorted(o.items()))
def acm():
    x=pd.read_excel(io.BytesIO(get("https://www.newyorkfed.org/medialibrary/media/research/data_indicators/ACMTermPremium.xls")),sheet_name=0)
    return {mk(pd.to_datetime(d)):float(v) for d,v in zip(x["DATE"],x["ACMTP10"]) if v==v}
def gold():
    o={}
    for l in get("https://raw.githubusercontent.com/datasets/gold-prices/main/data/monthly.csv").decode().split("\n")[1:]:
        p=l.strip().split(",")
        if len(p)>1: o[int(p[0][:4])*12+int(p[0][5:7])-1]=float(p[1])
    return o
def bc(n):
    d=json.loads(get(f"https://api.blockchain.info/charts/{n}?timespan=all&format=json&sampled=false"))["values"]
    return {datetime.date.fromtimestamp(v["x"]):float(v["y"]) for v in d if v["y"]}
def cm(m):
    o={};u=f"https://community-api.coinmetrics.io/v4/timeseries/asset-metrics?assets=btc&metrics={m}&frequency=1d&page_size=10000&start_time=2010-07-01"
    while u:
        d=json.loads(get(u))
        for r in d["data"]:
            if r.get(m): o[datetime.date.fromisoformat(r["time"][:10])]=float(r[m])
        u=d.get("next_page_url")
    return o
def corr(a,b):
    n=len(a); 
    if n<24: return float("nan")
    ma,mb=sum(a)/n,sum(b)/n; va=sum((x-ma)**2 for x in a); vb=sum((x-mb)**2 for x in b)
    return sum((x-ma)*(y-mb) for x,y in zip(a,b))/math.sqrt(va*vb) if va*vb else float("nan")
def test(title,sig,fwd,hs,warm=120,win=None):
    """sig: month->value, higher = cheaper. Rank only against what was known then."""
    print("\n##",title); ks0=sorted(set().union(*[set(s) for s in sig.values()]))
    for hz in hs:
        allr=[r for r in (fwd(k,hz) for k in ks0) if r is not None]
        print(f" hold {hz}m  any month avg {100*sum(allr)/len(allr):+.1f}%/y loss {100*sum(r<0 for r in allr)/len(allr):.0f}% n={len(allr)}")
        for n,s in sig.items():
            ks=sorted(s); rk={}
            for i,k in enumerate(ks):
                past=[s[j] for j in (ks[:i+1] if not win else ks[max(0,i-win):i+1])]
                if len(past)>=warm: rk[k]=100*sum(x<=s[k] for x in past)/len(past)
            q=[(rk[k],fwd(k,hz),k) for k in sorted(rk)]; now=rk[max(rk)] if rk else None
            q=[x for x in q if x[1] is not None]
            if len(q)<36: print(f"  {n:34} too short n={len(q)}"); continue
            a=[x[1] for x in q if x[0]>=67]; b=[x[1] for x in q if x[0]<=33]; m=len(q)//2
            f=lambda z: f"{100*sum(z)/len(z):+6.1f}% loss {100*sum(r<0 for r in z)/len(z):3.0f}% n{len(z):3}" if z else "none"
            c=lambda z: corr([x[0] for x in z],[x[1] for x in z])
            print(f"  {n:34} now {now:3.0f} raw {s[ks[-1]]:9.3f} @{ks[-1]//12}-{ks[-1]%12+1:02} | cheap {f(a)} | dear {f(b)} | corr {c(q):+.2f} 1st {c(q[:m]):+.2f} 2nd {c(q[m:]):+.2f}")
def last(s,k,n=12):
    for i in range(k,k-n,-1):
        if i in s: return s[i]
def cpi2():
    o={}
    for l in get("https://raw.githubusercontent.com/datasets/cpi-us/main/data/cpiai.csv").decode().split("\n")[1:]:
        q=l.strip().split(",")
        if len(q)>1 and q[1]: o[int(q[0][:4])*12+int(q[0][5:7])-1]=float(q[1])
    return dict(sorted(o.items()))
def cpi1():
    o={}
    for s0 in (1950,1970,1990,2010):
        d=json.loads(get(f"https://download.bls.gov/pub/time.series/cu/cu.data.1.AllItems")) if 0 else None
    return cpi()
C=safe("cpi",cpi1) or safe("cpi github",cpi2);
if C and max(C)<2026*12+9:
    # last months: published US CPI-U growth carried on at 3.3% a year so the real price stays comparable
    print("CPI file ends",max(C)//12,max(C)%12+1)
    m=max(C)
    for k in range(m+1,2026*12+12): C[k]=C[m]*1.033**((k-m)/12)
 TYX=safe("30y",lambda:h("^TYX")); TNX=safe("10y",lambda:h("^TNX")); FVX=safe("5y",lambda:h("^FVX")); IRX=safe("3m",lambda:h("^IRX")); A=safe("acm",acm)
SPX=safe("spx",lambda:h("^GSPC")); SI=safe("silver",lambda:h("SI=F")); CL=safe("oil",lambda:h("CL=F")); GDX=safe("gdx",lambda:h("GDX")); GC=safe("goldfut",lambda:h("GC=F")); G=safe("gold",gold); M2=safe("m2",lambda:fred("M2SL")); KW=safe("kw_tp",lambda:fred("THREEFYTP10"))
infl={k:100*(C[k]/last(C,k-12,2)-1) for k in C if last(C,k-12,2)}
def trend(k):  # slow-moving inflation, weights fade 1.3% a month, ten years
    w=s=0
    for i in range(1,121):
        if k-i in infl: s+=.987**i*infl[k-i]; w+=.987**i
    return s/w if w>40 else None
def zwin(s,k,n):
    w=[s[i] for i in range(k-n+1,k+1) if i in s]
    if len(w)<n*.9: return None
    m=sum(w)/len(w); return (s[k]-m)/max(math.sqrt(sum((x-m)**2 for x in w)/len(w)),.3)
clean=lambda d:{k:v for k,v in d.items() if v is not None}
def bond(y1,y0,n):  # one month return of a par bond bought at y0, now yielding y1
    c=y0/100; y=y1/100; N=n-1/12
    return c/12+ (c*(1-(1+y/2)**(-2*N))/y+(1+y/2)**(-2*N)) -1
for nm,Y,mat in (("TLT-like 30y bond",TYX,30),("BND-like 5y bond",FVX,5)):
    T={};v=1
    for k in sorted(Y):
        if k-1 in Y: v*=1+bond(Y[k],Y[k-1],mat)
        T[k]=v
    B={};v=1
    for k in sorted(IRX): v*=1+IRX[k]/1200; B[k]=v
    def tot(k,hz): return (T[k+hz]/T[k])**(12/hz)-1 if k+hz in T and k in T else None
    def exc(k,hz):
        t=tot(k,hz); return t-((B[k+hz-1]/B[k-1])**(12/hz)-1) if t is not None and k-1 in B and k+hz-1 in B else None
    S={"yield level":Y,"yield vs own 10y":clean({k:zwin(Y,k,120) for k in Y}),
     "yield change on year":{k:Y[k]-Y[k-12] for k in Y if k-12 in Y},
     "yield - trend inflation":clean({k:Y[k]-trend(k) if trend(k) else None for k in Y}),
     "yield - last year inflation":clean({k:Y[k]-last(infl,k-1,3) if last(infl,k-1,3) else None for k in Y}),
     "yield - 3m bill (curve)":{k:Y[k]-IRX[k] for k in Y if k in IRX},
     "ACM term premium 10y":{k:x for k,x in A.items()},"KW term premium 10y":{k:x for k,x in KW.items() if k in Y}}
    z=lambda d:(lambda m:{k:(x-m)/ (math.sqrt(sum((y-m)**2 for y in d.values())/len(d))) for k,x in d.items()})(sum(d.values())/len(d))
    a,b=S["yield - trend inflation"],S["yield - 3m bill (curve)"]; S["real yield + curve (sum)"]={k:a[k]+b[k] for k in a if k in b}
    S["trend: yield below 10m avg"]=clean({k:(sum(Y[k-i] for i in range(10))/10-Y[k]) if all(k-i in Y for i in range(10)) else None for k in Y})
    S={n:s for n,s in S.items() if s}
    test(nm+" / total return",S,tot,(12,36)); test(nm+" / minus cash",S,exc,(12,36))
# check synthetic against TLT
T=h("TLT",True); print("\nTLT real 2003-now %.2f"%(T[max(T)]/T[2003*12]))
# gold
g=dict(G); g.update({k:x for k,x in GC.items() if k>max(G)}); g={k:x for k,x in sorted(g.items()) if k>=1971*12}
RG={k:g[k]/last(C,k,14) for k in g if last(C,k,14)}
def fr(k,hz): return (RG[k+hz]/RG[k])**(12/hz)-1 if k+hz in RG and k in RG else None
neg=lambda d:{k:-x for k,x in d.items()}
S={"real price (CPI)":neg(RG),"vs own 10y trend":clean({k:(lambda z:-z if z is not None else None)(zwin({i:math.log(x)*10 for i,x in RG.items()},k,120)) for k in RG}),
 "gold / S&P500":{k:-g[k]/SPX[k] for k in g if k in SPX},"gold / M2":{k:-g[k]/last(M2,k,6) for k in g if last(M2,k,6)} if M2 else {},
 "gold / silver":{k:-g[k]/SI[k] for k in g if k in SI},"gold / oil":{k:-g[k]/CL[k] for k in g if k in CL and CL[k]>0},
 "miners / gold (cheap miners)":{k:-GDX[k]/g[k] for k in g if k in GDX},
 "real yield 10y - trend infl":clean({k:TNX[k]-trend(k) if k in TNX and trend(k) else None for k in g}),
 "10y yield - last yr inflation LOW":clean({k:-(TNX[k]-last(infl,k-1,3)) if k in TNX and last(infl,k-1,3) else None for k in g}),
 "momentum 12m":{k:g[k]/g[k-12]-1 for k in g if k-12 in g},"above 10m avg":{k:g[k]/(sum(g[k-i] for i in range(10))/10)-1 for k in g if all(k-i in g for i in range(10))},
 "drawdown from high":{k:1-g[k]/max(x for i,x in g.items() if i<=k) for k in g}}
S={n:s for n,s in S.items() if s}
test("Gold / real return since 1971",S,fr,(12,36,60,120)); 
test("Gold / 2000 on, all ranked on same months",{n:{k:x for k,x in s.items() if k>=2000*12} for n,s in S.items()},fr,(12,36,60),warm=60)
print("ranks today vs full history done")
# bitcoin
P=safe("btc price",lambda:cm("PriceUSD")) or safe("btc price bc",lambda:bc("market-price"))
MV=safe("mvrv cm",lambda:cm("CapMVRVCur")) or safe("mvrv bc",lambda:bc("mvrv")); MR=safe("miners rev",lambda:bc("miners-revenue")); HR=safe("hash",lambda:bc("hash-rate")); TX=safe("txvol",lambda:bc("estimated-transaction-volume-usd")); AD=safe("addr",lambda:bc("n-unique-addresses"))
try:
    y=yf.Ticker("BTC-USD").history(period="max",interval="1d")["Close"].dropna(); P={**P,**{t.date():float(v) for t,v in y.items()}}
except Exception as e: print(e)
D=sorted(P); day=datetime.timedelta(1); start=datetime.date(2009,1,3)
def avg(s,d,n):
    w=[s[d-day*i] for i in range(n) if d-day*i in s]; return sum(w)/len(w) if len(w)>n*.6 else None
ME={}
for d in D: ME[mk(d)]=d
pm={k:P[d] for k,d in ME.items()}
def fb(k,hz): return (pm[k+hz]/pm[k])**(12/hz)-1 if k+hz in pm else None
def ratio(s,n,m=1): 
    o={}
    for k,d in ME.items():
        a,b=avg(s,d,m),avg(s,d,n)
        if a and b: o[k]=-a/b
    return o
pl={}
lx=[(math.log((d-start).days),math.log(P[d])) for d in D]
for k,d in ME.items():
    q=[x for x,dd in zip(lx,D) if dd<=d][::7]
    if len(q)<100: continue
    mx=sum(a for a,_ in q)/len(q); my=sum(b for _,b in q)/len(q); s=sum((a-mx)*(b-my) for a,b in q)/sum((a-mx)**2 for a,_ in q)
    pl[k]=-(math.log(P[d])-my-s*(math.log((d-start).days)-mx))
S={"MVRV":{k:-(MV.get(d) or MV.get(d-day) or MV.get(d-3*day) or 0) for k,d in ME.items()},"price / 200-week avg":ratio(P,1400),"price / 200-day avg (Mayer)":ratio(P,200),
 "Puell (miner revenue)":ratio(MR,365,7),"drawdown from high":{k:1-P[d]/max(P[x] for x in D if x<=d) for k,d in ME.items()},"power-law gap":pl,
 "price / tx volume (NVT)":{k:-(P[d]/avg(TX,d,90)) for k,d in ME.items() if avg(TX,d,90)} if TX else {},
 "hash 30d/60d (HIGH)":neg(ratio(HR,60,30)),"momentum 12m":{k:pm[k]/pm[k-12]-1 for k in pm if k-12 in pm}}
S["MVRV"]={k:x for k,x in S["MVRV"].items() if x}
a=S["MVRV"];b=S["price / 200-week avg"]
S={n:s for n,s in S.items() if s}
test("BTC all history",S,fb,(12,24,36),warm=24)
test("BTC 2017 on",{n:{k:x for k,x in s.items() if k>=2015*12} for n,s in S.items()},fb,(12,24),warm=24)
for d0 in (datetime.date(2015,1,14),datetime.date(2018,12,15),datetime.date(2022,11,21),D[-1]):
    if d0 in P: print("BTC",d0,round(P[d0]),"MVRV",MV.get(d0) or MV.get(d0-2*day),"200w",round(P[d0]/avg(P,d0,1400),2) if avg(P,d0,1400) else None,"200d",round(P[d0]/avg(P,d0,200),2),"Puell",round(avg(MR,d0,7)/avg(MR,d0,365),2) if avg(MR,d0,7) else None)
