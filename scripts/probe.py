import json,statistics as st,yfinance as yf
S=json.load(open("scripts/syms.json"))
def ema(c,p):
    if len(c)<p: return [None]*len(c)
    k=2/(p+1); e=sum(c[:p])/p; o=[None]*(p-1)+[e]
    for v in c[p:]: e=v*k+e*(1-k); o.append(e)
    return o
def stages(c,p,win,flat,hold,band=0):
    ma=ema(c,p); out=[None]*len(c); cur=cand=None; k=0
    for i in range(p-1+win,len(c)):
        sl=ma[i]/ma[i-win]-1; d=c[i]/ma[i]-1
        raw=2 if d>band and sl>flat else 4 if d<-band and sl<-flat else 0
        want=raw or {2:3,3:3,4:1,1:1,None:1 if sl<=0 else 3}[cur]
        if want==cur: cand=None;k=0
        else:
            if want==cand:k+=1
            else: cand=want;k=1
            if k>=hold or cur is None: cur=want;cand=None;k=0
        out[i]=cur
    return out
def load(names):
    D={}
    for i in range(0,len(names),40):
        d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in names[i:i+40]:
            try: x=d[s].dropna(subset=["Close"]); x=x[x.index>="1995"]
            except Exception: continue
            if len(x)>100: D[s]=([float(v) for v in x["Close"]],[float(v) for v in x["Adj Close"]],[str(t.date()) for t in x.index])
    return D
A={"ETF":load(S["funds"]),"STOCK":load(S["stocks"])}
V={"30w sma-like":(30,8,.02,2,0),"200d h2":(40,8,.02,2,0),"200d h4":(40,8,.02,4,0),"200d w13 h4":(40,13,.02,4,0),"200d w13 h6 b3":(40,13,.02,6,.03),"200d w13 f1 h6":(40,13,.01,6,0),"200d w13 f3 h8":(40,13,.03,8,0),"200w w13 f.5 h4":(200,13,.005,4,0),"200w w26 f1 h4":(200,26,.01,4,0),"200w w13 f.5 h8":(200,13,.005,8,0)}
allD={**A["STOCK"],**A["ETF"]}
for n,v in V.items():
    for lab,D in A.items():
        f={k:[] for k in range(5)}; dd={k:[] for k in range(5)}; ch=yr=0; dur=[]
        for s,(c,a,_) in D.items():
            z=stages(c,*v); q=[x for x in z if x]; yr+=len(q)/52; run=0
            for i in range(1,len(q)):
                run+=1
                if q[i]!=q[i-1]: ch+=1; dur.append(run); run=0
            for i in range(0,len(c)-52,4):
                if z[i]: r=a[i+52]/a[i]-1; m=min(a[i:i+27])/a[i]-1<-.2; f[z[i]].append(r);f[0].append(r);dd[z[i]].append(m);dd[0].append(m)
        N=len(f[0]); print("SV",n,lab,"chg/yr",round(ch/yr,2),"med wks",st.median(dur),{k:(f"{100*len(f[k])/N:.0f}%",round(100*st.median(f[k]),1),round(100*sum(dd[k])/len(dd[k]))) for k in f if f[k]})
    for s in ("NEE","NVDA","NVO","BTC-USD","GLD","MCD"):
        c,_,t=allD[s]; z=stages(c,*v); o=[]
        for i in range(max(1,len(c)-270),len(c)):
            if z[i] and (not o or o[-1][1]!=z[i]): o.append((t[i][2:],z[i]))
        print("SH",n,s,len(o),o)
    print("SN",n,{k:sum(1 for s in S["stocks"] if s in allD and stages(allD[s][0],*v)[-1]==k) for k in (None,1,2,3,4)})
