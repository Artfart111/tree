import csv, io, json, math, time, urllib.request, warnings
import yfinance as yf
warnings.filterwarnings("ignore")
def get(u, h={"User-Agent":"Mozilla/5.0"}): return urllib.request.urlopen(urllib.request.Request(u,headers=h),timeout=60).read().decode()
def hist(s,p="max",i="1mo",adj=False):
    x=yf.Ticker(s).history(period=p,interval=i,auto_adjust=adj)["Close"].dropna(); return [(t.year+(t.month-1)/12+(t.day-1)/365,float(v)) for t,v in x.items()]
c01=lambda x:max(0,min(1,x))
def corr(a,b):
    n=len(a)
    if n<24: return None
    ma,mb=sum(a)/n,sum(b)/n; sa=math.sqrt(sum((x-ma)**2 for x in a)); sb=math.sqrt(sum((x-mb)**2 for x in b))
    return round(sum((x-ma)*(y-mb) for x,y in zip(a,b))/(sa*sb),2) if sa*sb else None
def z(v,cur,fl): m=sum(v)/len(v); sd=max(math.sqrt(sum((x-m)**2 for x in v)/len(v)),fl); return m,c01(.5+(cur-m)/sd/4)*100
def ahead(P,t,y):
    a=[v for u,v in P if u<=t+.02]; b=[v for u,v in P if u>=t+y-.02]; return (b[0]/a[-1])**(1/y)-1 if a and b else None
def study(name,sig,P,ys=(1,3,5)):
    for y in ys:
        q=[(s,ahead(P,t,y)) for t,s in sig]; q=[(s,r) for s,r in q if r is not None]
        if len(q)<24: print("  ",name,y,"y: too short",len(q)); continue
        hi=[r for s,r in q if s>=60]; lo=[r for s,r in q if s<40]
        print("  ",name,f"{y}y n={len(q)} corr={corr([a for a,_ in q],[b for _,b in q])} cheap: {len(hi)} avg {100*sum(hi)/len(hi) if hi else float('nan'):.1f}%/y neg {100*sum(r<0 for r in hi)/len(hi) if hi else float('nan'):.0f}% | dear: {len(lo)} avg {100*sum(lo)/len(lo) if lo else float('nan'):.1f}%/y")
for ys,etf in (("^TYX","TLT"),("^FVX","BND")):
    Y=hist(ys); Y=[(t,v/10 if v>20 else v) for t,v in Y]; P=hist(etf,adj=True); cur=Y[-1][1]; T=Y[-1][0]
    print("##",etf,"yield",cur,"history from",round(Y[0][0],1),"n",len(Y),"etf from",round(P[0][0],1))
    for w in (5,10,15,20,30,99):
        v=[x for t,x in Y if t>T-w]; m,s=z(v,cur,.3); print("  now window",w,"mean",round(m,2),"score",round(s),"pctile",round(100*sum(x<cur for x in v)/len(v)))
    for w in (5,10,20):
        sig=[]
        for t,x in Y:
            v=[b for a,b in Y if t-w<a<=t]
            if t-w>=Y[0][0]-.1 and t>=P[0][0]: sig.append((t,z(v,x,.3)[1]))
        study(f"window {w}",sig,P)
cpi={}
for a in range(1970,time.gmtime().tm_year+1,10):
    d=json.loads(get(f"https://api.bls.gov/publicAPI/v2/timeseries/data/CUUR0000SA0?startyear={a}&endyear={min(a+9,time.gmtime().tm_year)}"))
    for s in d["Results"]["series"]:
        for r in s["data"]:
            if r["period"]!="M13":
                try: cpi[int(r["year"])+(int(r["period"][1:])-1)/12]=float(r["value"])
                except ValueError: pass
print("## CPI from",min(cpi),"n",len(cpi)); L=cpi[max(cpi)]
G=hist("GC=F"); print("GC=F from",G[0]); old=[]
for u in ("https://raw.githubusercontent.com/datasets/gold-prices/main/data/monthly.csv",):
    try:
        for r in csv.reader(io.StringIO(get(u))):
            try: y,m=r[0].split("-")[:2]; old.append((int(y)+(int(m)-1)/12,float(r[1])))
            except Exception: pass
        print("old gold",len(old),old[0],old[-1])
    except Exception as e: print("old gold",e)
def cp(t): return cpi[min(cpi,key=lambda k:abs(k-t))]
g0=G[0][0]; A=[(t,v) for t,v in old if 1975<=t<g0]+G; R=[(t,v*L/cp(t)) for t,v in A]; cur=R[-1][1]
print("real gold now",round(cur),"peak1980",max(v for t,v in R if 1979<t<1982) if R[0][0]<1981 else None)
def trend(v,cur,T):
    n=len(v); mx=sum(t for t,_ in v)/n; my=sum(math.log(x) for _,x in v)/n
    b=sum((t-mx)*(math.log(x)-my) for t,x in v)/sum((t-mx)**2 for t,_ in v); sd=math.sqrt(sum((math.log(x)-my-b*(t-mx))**2 for t,x in v)/n)
    f=my+b*(T-mx); return math.exp(f),b,c01(.5-(math.log(cur)-f)/max(sd,.08)/4)*100
for st in (1975,2000,2006,2016):
    v=[(t,x) for t,x in R if t>=st]
    if v[0][0]>st+1.5: print("no data from",st); continue
    lv=[math.log(x) for _,x in v]; m=sum(lv)/len(lv); sd=math.sqrt(sum((x-m)**2 for x in lv)/len(lv)); f,b,ts=trend(v,cur,R[-1][0])
    print("  from",st,"pct-score",round(100*sum(x>cur for _,x in v)/len(v)),"z-score",round(c01(.5-(math.log(cur)-m)/sd/4)*100),"mean",round(math.exp(m)),"| trend value",round(f),"trend %/y",round(b*100,1),"trend-score",round(ts))
for nm,fn in (("pct since start",lambda v,x,t:100*sum(b>x for _,b in v)/len(v)),("z since start",lambda v,x,t:(lambda lv:c01(.5-(math.log(x)-sum(lv)/len(lv))/max(math.sqrt(sum((q-sum(lv)/len(lv))**2 for q in lv)/len(lv)),.08)/4)*100)([math.log(b) for _,b in v])),("trend since start",lambda v,x,t:trend(v,x,t)[2])):
    sig=[(t,fn([p for p in R if p[0]<=t],x,t)) for t,x in R if t>=R[0][0]+10]; study("gold "+nm,sig,R)
W=hist("BTC-USD","max","1wk"); I=hist("IBIT","max","1wk"); c=[v for _,v in W]; print("## BTC weekly",len(W),"from",W[0],"last",W[-1],"IBIT weekly",len(I))
def ema(c,n=200):
    k=2/(n+1); e=sum(c[:n])/n
    out=[None]*(n-1)+[e]
    for x in c[n:]: e=x*k+e*(1-k); out.append(e)
    return out
E=ema(c); D=[v for _,v in hist("BTC-USD","5y","1d")]; Ed=ema(D)[-1]
print("dist ema200w",round(c[-1]/E[-1]-1,3),"ema200d",round(D[-1]/Ed-1,3),"daily bars",len(D))
M=[(W[i][0],c[i]/(sum(c[i-199:i+1])/200)) for i in range(199,len(c))]
sig=[(t,100*sum(y>x for _,y in M[:i+1])/(i+1)) for i,(t,x) in enumerate(M) if i>=52]; study("btc 200w pct",sig,W,(1,3))
full=[(t,100*sum(y>x for _,y in M)/len(M)) for t,x in M]; print("mult now",round(M[-1][1],3),"min",round(min(x for _,x in M),3),"weeks below 1:",sum(x<1 for _,x in M),"of",len(M))
