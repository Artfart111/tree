import time, math, sys, json, collections
from concurrent.futures import ThreadPoolExecutor
import yfinance as yf
import fund_scan as f, valuation as va, quality as qa
Y=va.YEAR
live=json.load(open("scripts/live.json")); R={r["sym"]:r for r in live["rows"]}
SEC=[s for s,_,_ in f.SECTORS]
W={}; NAME={}; GROUP={}
for r in live["rows"]:
    for h in r["holdings"]:
        W.setdefault(r["sym"],{})[h["sym"]]=h["weight"]
        if h.get("peerGroup"): GROUP[h["sym"]]=h["peerGroup"]
def px(sym,adj):
    for a in range(3):
        try:
            c=yf.Ticker(sym).history(period="max",interval="1wk",auto_adjust=adj)["Close"].dropna()
            if len(c): return [(t.timestamp(),float(v)) for t,v in c.items()]
        except Exception: pass
        time.sleep(2)
    return []
def load(s):
    p,q=px(s,False),px(s,True); eps=f.reported_eps(s)
    return s,{"p":p,"adj":q,"eps":eps}
syms=sorted({s for r in W.values() for s in r})
with ThreadPoolExecutor(6) as ex: D=dict(ex.map(load,syms))
print("stocks",len(D),"with eps",sum(1 for d in D.values() if len(d["eps"])>=20))
starts=sorted(time.gmtime(d["eps"][0][0]).tm_year for d in D.values() if d["eps"]); print("eps starts median",starts[len(starts)//2],"min",starts[0])
def grid(series):
    out={}
    for t,v in series: out[round(t/(28*86400))]=(t,v)
    return out
def fwd(g,m,n):  # n 28-day steps
    return g[m+n][1]/g[m][1]-1 if m in g and m+n in g and g[m][1]>0 else None
def ranks(x):
    o=sorted(range(len(x)),key=lambda i:x[i]); r=[0]*len(x)
    i=0
    while i<len(o):
        j=i
        while j+1<len(o) and x[o[j+1]]==x[o[i]]: j+=1
        for k in range(i,j+1): r[o[k]]=(i+j)/2
        i=j+1
    return r
def corr(a,b):
    n=len(a); ma,mb=sum(a)/n,sum(b)/n; va_=sum((x-ma)**2 for x in a); vb=sum((x-mb)**2 for x in b)
    return sum((x-ma)*(y-mb) for x,y in zip(a,b))/math.sqrt(va_*vb) if va_*vb>0 else None
def evaluate(title,score,G,mins):
    """score[sym][m] -> value; compare with the group's average that same month"""
    months=sorted({m for s in score.values() for m in s})
    for n,lab in ((13,"1y"),(39,"3y")):
        ics=[];b=collections.defaultdict(list);bm=collections.defaultdict(lambda:collections.defaultdict(list))
        for m in months:
            q=[(s[m],fwd(G[k],m,n)) for k,s in score.items() if m in s and s[m] is not None and k in G]
            q=[x for x in q if x[1] is not None]
            if len(q)<mins: continue
            avg=sum(x[1] for x in q)/len(q); c=corr(ranks([x[0] for x in q]),ranks([x[1] for x in q]))
            if c is not None: ics.append((m,c))
            for v,r in q:
                k="cheap" if v>=60 else "dear" if v<40 else "mid"; bm[m][k].append(r-avg)
        for m in bm:
            for k,v in bm[m].items(): b[k].append(sum(v)/len(v))
        if len(ics)<20: print(f"  {title:44} {lab} too short"); continue
        h=len(ics)//2; a=lambda z:sum(c for _,c in z)/len(z)
        y=1 if n==13 else 3
        print(f"  {title:44} {lab} IC {a(ics):+.3f} (1st {a(ics[:h]):+.3f} 2nd {a(ics[h:]):+.3f}) months+ {100*sum(c>0 for _,c in ics)/len(ics):3.0f}% n={len(ics)} | vs avg/yr "+" ".join(f"{k} {100*sum(v)/len(v)/y:+.1f}%" for k,v in sorted(b.items())))
# ---------- stocks
EY={};EYR={};EM={};MO={};QU={};GA={};EYF={}
for s,d in D.items():
    if len(d["eps"])<12 or len(d["p"])<250: continue
    EY[s]=va.ey_series(d["p"],d["eps"],steady=True); EYR[s]=va.ey_series(d["p"],d["eps"]); EYF[s]=va.ey_series(d["p"],d["eps"],5); GA[s]=grid(d["adj"])
    p=[v for _,v in d["p"]]; e=sum(p[:200])/200; k=2/201; em={};
    for i in range(200,len(p)):
        e=p[i]*k+e*(1-k); em[round(d["p"][i][0]/(28*86400))]=f.ema_score(p[i]/e-1,True)
    EM[s]=em; g=GA[s]; MO[s]={m:50+100*max(-.5,min(.5,g[m-1][1]/g[m-13][1]-1)) for m in g if m-1 in g and m-13 in g}
    qq={}
    for m,(t,_) in EY[s].items():
        kn=[x for x in d["eps"] if x[0]<=t]; ye=qa.yearly_eps(kn)
        if len(ye)>=6:
            ch=qa.changes(ye); up=sum(1 for x in ch if x>=qa.FLAT)/len(ch); st=.6*f.clamp01((up-.4)/.6)+.4*f.clamp01(1+min(min(ch),0)/.4)
            qq[m]=100*(st*.35+f.clamp01(qa.steady_growth(ye)/.15)*.25)/.60
    QU[s]=qq
def own(ey,floor,years=(5,10)):
    out={}; it=sorted(ey.items()); L=[]
    for m,(t,e) in it:
        if e>0.004: L.append((t,math.log(1/e)))
        else: continue
        z=[]
        for y in years:
            v=[x for tt,x in L if tt>=t-y*Y]
            if len(v)<36: continue
            mu=sum(v)/len(v); sd=max(math.sqrt(sum((x-mu)**2 for x in v)/len(v)),floor); z.append((L[-1][1]-mu)/sd)
        if z: out[m]=100*f.clamp01(.5-sum(z)/len(z)/4)
    return out
US=[s for s in EY if s in GROUP]; FO=[s for s in EY if s not in GROUP]
months=sorted({m for s in EY for m in EY[s]})
med={}
for m in months:
    by=collections.defaultdict(list)
    for s in US:
        if m in EY[s] and EY[s][m][1]>.004: by[GROUP[s]].append(1/EY[s][m][1])
    for g,v in by.items():
        if len(v)>=4: med[(m,g)]=sorted(v)[len(v)//2]
peer={s:{m:100*f.clamp01(1.5-(1/e)/med[(m,GROUP[s])]) for m,(t,e) in EY[s].items() if e>.004 and (m,GROUP[s]) in med} for s in US}
def comb(parts,syms):
    o={}
    for s in syms:
        ms=set.intersection(*[set(p[s]) for p,_ in parts]); o[s]={m:sum(p[s][m]*w for p,w in parts)/sum(w for _,w in parts) for m in ms}
    return o
O10={s:own(EY[s],.10) for s in EY}; O20={s:own(EY[s],.20) for s in EY}; O5={s:own(EY[s],.10,(5,)) for s in EY}; OR={s:own(EYR[s],.10) for s in EY}; O5E={s:own(EYF[s],.10) for s in EY}
def fixed(ds,since): return {s:{m:v for m,v in d.items() if m>=since} for s,d in ds.items()}
print("\n## STOCKS US",len(US),"foreign",len(FO))
pick=lambda d,ss:{s:d[s] for s in ss}
val=comb([(O10,.7),(peer,.3)],US)
base={s:set(val[s])&set(EM[s])&set(MO[s])&set(QU[s]) for s in US}
only=lambda d,ss=US:{s:{m:d[s][m] for m in base[s] if m in d[s]} for s in ss}
for n,d in (("own past, floor .10 (app)",O10),("own past, floor .20",O20),("own past 5y only",O5),("own past, plain profits",OR),("own past, 5y avg profits",O5E),("peers only",peer),("APP VALUATION 70/30",val),("50/50 own/peers",comb([(O10,.5),(peer,.5)],US)),("30/70 own/peers",comb([(O10,.3),(peer,.7)],US)),
 ("EMA200 below=good (app)",EM),("EMA200 above=good",{s:{m:100-v for m,v in EM[s].items()} for s in US}),("momentum 12m",MO),("quality (history part)",QU),
 ("APP TOTAL 60/25/15",comb([(val,.60),(QU,.25),(EM,.15)],US)),("val70 qual30",comb([(val,.7),(QU,.3)],US)),("val50 qual50",comb([(val,.5),(QU,.5)],US)),("val60 qual25 mom15",comb([(val,.6),(QU,.25),(MO,.15)],US)),("val40 qual30 mom30",comb([(val,.4),(QU,.3),(MO,.3)],US))):
    evaluate(n,only(d),GA,20)
print("\n## STOCKS FOREIGN")
for n,d in (("own past (app)",O10),("own past floor .20",O20),("EMA below=good",EM),("momentum",MO),("quality",QU),("APP TOTAL",comb([(O10,.60),(QU,.25),(EM,.15)],FO))): evaluate(n,pick(d,FO),GA,20)
# ---------- sector funds
print("\n## SECTORS (today's top 10 held throughout)")
tnx=[(t,v/10 if v>20 else v) for t,v in px("^TNX",False)]
FP={};FA={};E={}
for s in SEC:
    p,a=px(s,False),px(s,True); FP[s]=p; FA[s]=grid(a)
    c=[v for _,v in p]; e=sum(c[:200])/200; o={}
    for i in range(200,len(c)): e=c[i]*2/201+e*(1-2/201); o[round(p[i][0]/(28*86400))]=f.ema_score(c[i]/e-1,True)
    E[s]=o
def fser(s,src):
    hs=[{"weight":w,"k":src[x]} for x,w in W[s].items() if x in src]; h,_,cv,n=va.fund_pe(hs,"k"); return {round(t/(28*86400)):(t,1/v) for t,v in h}
P1={s:fser(s,EY) for s in SEC};P5={s:fser(s,EYF) for s in SEC};PR={s:fser(s,EYR) for s in SEC}
def pesc(src,fl,yrs=(5,10)): return {s:own(src[s],fl,yrs) for s in SEC}
mk={}
for m in {m for s in SEC for m in P1[s]}:
    v=[P1[s][m][1] for s in SEC if m in P1[s]]
    if len(v)>=9: mk[m]=sum(v)/len(v)
rel={s:{m:(t,e/mk[m]) for m,(t,e) in P1[s].items() if m in mk} for s in SEC}
A=pesc(P1,.08); A15=pesc(P1,.15); A25=pesc(P1,.25)
lvl={s:{m:100*f.clamp01(1.5-mk[m]/P1[s][m][1]) for m in P1[s] if m in mk and P1[s][m][1]>.004} for s in SEC}
rl={s:own(rel[s],.08) for s in SEC}
DV={}
for s in SEC:
    ys=va.yield_series(FP[s],f.dividends(s)); g={};sp={}
    yy=[(t,y) for t,y in ys if y>0]
    for i,(t,y) in enumerate(yy):
        u=va.usable_yield(yy[:i+1],t)
        if u: g[round(t/(28*86400))]=va.own_score(yy[:i+1],u,t,high_is_cheap=True)[0]
        r=[x for tt,x in tnx if tt<=t]; 
        if r: sp[i]=(t,y-r[-1]/100)
    DV[s]={k:v for k,v in g.items() if v is not None}
B=pesc(P5,.08)
app={}
for s in SEC:
    if s in("XLE","XLB"): pr=[(A,.4),(B,.6)]
    elif s in("XLU","XLRE"): pr=[(A,.3),(DV,.4)]
    else: pr=[(A,1)]
    app[s]=comb(pr,[s])[s]
MS={s:{m:50+100*max(-.5,min(.5,g[m-1][1]/g[m-13][1]-1)) for m in g if m-1 in g and m-13 in g} for s,g in FA.items()}
fund={s:{} for s in SEC}
for s in SEC:
    for m in A[s]:
        z=[(W[s][x],QU[x][m]) for x in W[s] if x in QU and m in QU[x]]
        if len(z)>=5: fund[s][m]=sum(a*b for a,b in z)/sum(a for a,_ in z)
bs={s:set(app[s])&set(E[s])&set(MS[s])&set(fund[s])&set(rl[s]) for s in SEC}
ob=lambda d:{s:{m:d[s][m] for m in bs[s] if m in d[s]} for s in SEC}
for n,d in (("P/E own past floor .08",A),("P/E own past floor .15",A15),("P/E own past floor .25",A25),("P/E plain profits",pesc(PR,.08)),("5y avg profits own past",B),("dividend yield own past",DV),("P/E relative to market, own past",rl),("P/E level against market",lvl),("APP-LIKE VALUATION (no fwd P/E)",app),("app + relative 50/50",comb([(app,.5),(rl,.5)],SEC)),
  ("EMA below=good (app)",E),("momentum",MS),("quality of holdings",fund),("APP TOTAL",comb([(app,.6),(fund,.25),(E,.15)],SEC)),("val60 qual25 mom15",comb([(app,.6),(fund,.25),(MS,.15)],SEC))): evaluate(n,ob(d),FA,8)
# each fund against its own history: does cheap beat dear in absolute terms?
print("\n## label against what the same fund did next (total return per year)")
for s in SEC:
    out=[]
    for n,yr in ((13,1),(39,3)):
        q=[(v,fwd(FA[s],m,n)) for m,v in app[s].items()]; q=[(v,(1+r)**(1/yr)-1) for v,r in q if r is not None]
        for k,lo,hi in (("cheap",60,101),("mid",40,60),("dear",-1,40)):
            z=[r for v,r in q if lo<=v<hi]; out.append(f"{k} {100*sum(z)/len(z):+5.1f}% n{len(z)}" if z else k+" -")
    print("  ",s,"1y:",*out[:3],"| 3y:",*out[3:])
allv=[v for s in SEC for v in app[s].values()]; print("share cheap/mid/dear",[round(100*sum(lo<=v<hi for v in allv)/len(allv)) for lo,hi in((60,101),(40,60),(-1,40))])
for fl,d in ((.08,A),(.15,A15),(.25,A25)):
    v=[x for s in SEC for x in d[s].values()]; print("floor",fl,[round(100*sum(lo<=x<hi for x in v)/len(v)) for lo,hi in((60,101),(40,60),(-1,40))],"now",{s:round(d[s][max(d[s])]) for s in SEC})
print("relative to market now",{s:round(rl[s][max(rl[s])]) for s in SEC}); print("level vs market now",{s:round(lvl[s][max(lvl[s])]) for s in SEC})
# currency check: scoring P/E against the P/E shown
print("\n## scoring P/E / shown P/E far apart")
for r in live["rows"]:
    for h in r["holdings"]:
        s=h["sym"]
        if s in EYR and EYR[s] and h.get("pe"):
            e=EYR[s][max(EYR[s])][1]; c=EY[s][max(EY[s])][1]
            if e>0 and not 0.7<(1/e)/h["pe"]<1.4: print(f"  {r['sym']}/{s} shown {h['pe']:.1f} plain {1/e:.1f} capped {1/c if c>0 else 0:.1f}")
