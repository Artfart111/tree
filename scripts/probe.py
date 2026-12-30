import json,statistics as st,yfinance as yf
S=json.load(open("scripts/syms.json")); names=S["stocks"]+S["funds"]
def ema(c,p):
    k=2/(p+1); e=sum(c[:p])/p; o=[None]*(p-1)+[e]
    for v in c[p:]: e=v*k+e*(1-k); o.append(e)
    return o
def stages(c,p=40,win=13,flat=.02,hold=6,band=.03):
    ma=ema(c,p); out=[None]*len(c); cur=cand=None;k=0
    for i in range(p-1+win,len(c)):
        sl=ma[i]/ma[i-win]-1; q=c[i]/ma[i]-1; raw=2 if q>band and sl>flat else 4 if q<-band and sl<-flat else 0
        want=raw or {2:3,3:3,4:1,1:1,None:1 if sl<=0 else 3}[cur]
        if want==cur:cand=None;k=0
        else:
            if want==cand:k+=1
            else:cand=want;k=1
            if k>=hold or cur is None:cur=want;cand=None;k=0
        out[i]=cur
    return out
B=(("<24",0,.236),("24-38",.236,.382),("38-50",.382,.5),("50-62",.5,.618),("62-79",.618,.786),("79-100",.786,1),(">100",1,99))
T={b[0]:{2:0,4:0} for b in B}; E={b[0]:{2:0,4:0} for b in B}; D={s:{b[0]:[] for b in B} for s in (1,2,3,4)}
for i in range(0,len(names),40):
    d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
    for s in names[i:i+40]:
        try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1995"]
        except Exception:continue
        c=[float(v) for v in x["Close"]];H=[float(v) for v in x["High"]];L=[float(v) for v in x["Low"]];a=[float(v) for v in x["Adj Close"]]
        if len(c)<330:continue
        z=stages(c); nxt=[None]*len(c); q=None
        for j in range(len(c)-2,-1,-1):
            if z[j+1]!=z[j]: q=z[j+1]
            nxt[j]=q
        for j in range(260,len(c)-1):
            f=j-259; ih=max(range(f,j+1),key=lambda t:H[t]); ll=min(L[f:ih+1]); 
            if H[ih]<=ll*1.2: continue
            r=(H[ih]-c[j])/(H[ih]-ll); b=next(k for k,lo,hi in B if r<hi)
            if z[j]==3 and nxt[j] in(2,4):
                if j%4==0: T[b][nxt[j]]+=1
                if z[j-1]==2: E[b][nxt[j]]+=1
            if j%4==0 and j+26<len(c): D[z[j]][b].append(min(a[j:j+27])/a[j]-1<-.2)
for lab,t in (("any week in stage3",T),("first week of stage3",E)):
    for b,v in t.items():
        n=v[2]+v[4]; print("FS",lab,b,"n",n,"-> stage4",f"{100*v[4]/n:.0f}%" if n else "-")
    n=sum(v[2]+v[4] for v in t.values()); print("FS",lab,"all",n,f"{100*sum(v[4] for v in t.values())/n:.0f}%")
for s in D: print("FS drop>20% in 6m, stage",s,{b:(len(v),f"{100*sum(v)/len(v):.0f}%") for b,v in D[s].items() if len(v)>50})
