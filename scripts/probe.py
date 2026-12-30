import json,statistics as st,yfinance as yf
S=json.load(open("scripts/syms.json"))
def stages(c,flat,hold):
    """Weinstein: 30-week average, its slope over 8 weeks, and the side the price is on."""
    n=len(c); ma=[None]*n; s=0
    for i,v in enumerate(c):
        s+=v
        if i>=30: s-=c[i-30]
        if i>=29: ma[i]=s/30
    out=[None]*n; cur=None; cand=None; k=0
    for i in range(37,n):
        sl=ma[i]/ma[i-8]-1; up=c[i]>ma[i]
        raw=2 if up and sl>flat else 4 if (not up) and sl<-flat else 0
        if raw==0:
            want={2:3,3:3,4:1,1:1,None:1 if sl<=0 else 3}[cur]
        else: want=raw
        if want==cur: cand=None;k=0
        else:
            if want==cand:k+=1
            else: cand=want;k=1
            if k>=hold or cur is None: cur=want;cand=None;k=0
        out[i]=cur
    return out,ma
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
for flat,hold in ((.01,1),(.01,2),(.02,2),(.02,3),(.03,2)):
    for lab,D in A.items():
        f={0:[],1:[],2:[],3:[],4:[]}; f52={0:[],1:[],2:[],3:[],4:[]}; dd={1:[],2:[],3:[],4:[]}; dur={1:[],2:[],3:[],4:[]}; ch=0; yrs=0
        for s,(c,a,_) in D.items():
            z,_m=stages(c,flat,hold); run=0; yrs+=len(c)/52
            for i in range(37,len(c)):
                if z[i]!=z[i-1] and z[i-1]: dur[z[i-1]].append(run); run=0; ch+=1
                run+=1
                if i+26<len(c) and i%4==0: r=a[i+26]/a[i]-1; f[z[i]].append(r); f[0].append(r); dd[z[i]].append(min(a[i:i+27])/a[i]-1)
                if i+52<len(c) and i%4==0: r=a[i+52]/a[i]-1; f52[z[i]].append(r); f52[0].append(r)
        N=len(f[0]); print("ST",lab,flat,hold,"changes/yr",round(ch/yrs,1),{k:(f"{100*len(f[k])/N:.0f}%","6m med",round(100*st.median(f[k]),1),"win",round(100*sum(x>0 for x in f[k])/len(f[k])),"12m",round(100*st.median(f52[k]),1),*( ("dd>20%",round(100*sum(x<-.2 for x in dd[k])/len(dd[k])),"weeks",st.median(dur[k])) if k else ())) for k in f})
flat,hold=.02,2
allD={**A["STOCK"],**A["ETF"]}; now={s:stages(d[0],flat,hold)[0][-1] for s,d in allD.items()}
print("ST NOW funds",{k:[s for s in S["funds"] if now.get(s)==k] for k in (1,2,3,4)}); print("ST NOW stocks",{k:sum(now.get(s)==k for s in S["stocks"]) for k in (1,2,3,4)}); print("ST DCA",{s:now.get(s) for s in S["dca"]})
for s in ("NEE","NVDA","NVO","BTC-USD","GLD","MCD"):
    c,_,t=allD[s]; z,_m=stages(c,flat,hold); o=[]
    for i in range(max(38,len(c)-270),len(c)):
        if not o or o[-1][1]!=z[i]: o.append((t[i],z[i]))
    print("ST HIST",s,o)
