import json,time,numpy as np,yfinance as yf
from multiprocessing import Pool
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import roc_auc_score
from mx import ema,rsi,machine,names
def feats(a):
    s,O,H,L,C,A,V,T=a; n=len(C); L=np.where(L>0,L,C); H=np.maximum(H,C); e40=ema(C,40); e200=ema(C,200); R=rsi(C)
    pc=np.concatenate([[C[0]],C[:-1]]); tr=np.maximum(H-L,np.maximum(abs(H-pc),abs(L-pc)))/pc; tr=np.clip(tr,0,1)
    atr=np.array([tr[max(0,i-13):i+1].mean() for i in range(n)]); la=np.array([tr[max(0,i-155):i+1].mean() for i in range(n)])  # 14 weeks, and the usual level over 3 years
    f=dict(d=np.zeros(n),sl=np.zeros(n),lw=np.zeros(n)); g={k:v.copy() for k,v in f.items()}; fib=np.zeros(n);fibr=np.zeros(n);vol=np.zeros(n);r=np.sign(np.diff(C,prepend=C[0]))
    for i in range(53,n):
        x=C[i]/e40[i]-1; y=e40[i]/e40[i-13]-1 if not np.isnan(e40[i-13]) else 0; q=C[i]/e200[i]-1 if not np.isnan(e200[i]) else 0; m=max(la[i],.004)/.055  # 5.5% = the middle stock
        for D,k in ((f,1),(g,m)): D["d"][i]=np.clip(x/.15/k,-1,1);D["sl"][i]=np.clip(y/.08/k,-1,1);D["lw"][i]=np.clip(q/.25/k,-1,1)
        b=max(0,i-259);ih=b+int(np.argmax(H[b:i+1]));ll=L[b:ih+1].min();dep=(H[ih]-C[i])/(H[ih]-ll) if H[ih]>ll*1.1 else .5
        fib[i]=np.clip(1-2*dep,-1,1);vv=V[i-25:i+1];t=vv.sum();vol[i]=np.clip((vv*r[i-25:i+1]).sum()/t/.3,-1,1) if t>0 else 0
    return s,f,g,dict(fib=fib,rsi=np.clip((R-50)/20,-1,1),vol=vol),atr,la
def sc(D,X,w): 
    s=(20*D["d"]+20*D["sl"]+10*D["lw"]); t=50
    for k,v in w.items(): s=s+v*X[k]; t+=v
    return s/t
WS={"ema":{},"rsi":dict(rsi=15),"fib":dict(fib=15),"vol":dict(vol=15),"all":dict(rsi=15,fib=15,vol=10)}
GR=[(w,T,h) for w in WS for T in (.1,.2,.3) for h in (2,4,8)]
def sharpe(z,A,lo,hi):
    p=np.array([0 if v==4 else 1 for v in z]); r=np.diff(np.log(A)); p=p[:-1]; q=p*r; x=q[lo:hi-1]; return float(x.mean()/x.std()*52**.5) if len(x)>50 and x.std()>0 else 0.
def tune(a):
    s,D,X,A,T=a; y=np.array(T); hi=int((y<2016).sum())
    if hi<420: return s,None
    best=max(GR,key=lambda p:sharpe(machine(sc(D,X,WS[p[0]]),p[1],p[2]),A,200,hi)); return s,best
if __name__=="__main__":
    J=[]
    for i in range(0,len(names),40):
        d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in names[i:i+40]:
            try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1998"]
            except Exception:continue
            if len(x)<330:continue
            if (x.index[-1]-x.index[-2]).days<7:
                b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc;x.iloc[-1,c("Close")]=b["Close"];x.iloc[-1,c("Adj Close")]=b["Adj Close"];x.iloc[-1,c("High")]=max(x["High"].iloc[-1],b["High"]);x.iloc[-1,c("Low")]=min(x["Low"].iloc[-1],b["Low"])
            J.append((s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy()));
            if s in("NVO","NVDA","XLE","GLD","NEE","BTC-USD"):DT=globals().setdefault("DT",{});DT[s]=[int(t.timestamp()) for t in x.index]
    with Pool(4) as p: G={r[0]:r[1:] for r in p.imap_unordered(feats,J,chunksize=4)}
    D={a[0]:a for a in J}; med={s:float(np.median(G[s][4][200:])) for s in D}; print("AX symbols",len(D),"usual weekly ATR%",{s:round(100*med[s],1) for s in ("NVO","NVDA","XLE","GLD","NEE","BTC-USD","BND","TLT","XLP","KO") if s in med},"median",round(100*np.median(list(med.values())),2))
    ks=sorted(med,key=med.get); third=len(ks)//3; B={"calm":set(ks[:third]),"middle":set(ks[third:2*third]),"wild":set(ks[2*third:])}
    X=[];y=[];yr=[];ya=[]
    for s,a in D.items():
        A,T=a[5],a[7];f,g,x,atr,la=G[s]
        for j in range(200,len(A)-26,4):
            X.append([f["d"][j],f["sl"][j],f["lw"][j],la[j],atr[j]/max(la[j],.002)]);y.append(A[j:j+27].min()/A[j]-1<-.2);ya.append(A[j:j+27].min()/A[j]-1<-4*la[j]);yr.append(T[j])
    X,y,yr,ya=map(np.array,(X,y,yr,ya));tr,te=yr<2015,yr>=2016
    def auc(c,y):return round(roc_auc_score(y[te],LogisticRegression(max_iter=1000).fit(X[tr][:,c]*[1,1,1,20,1][:0] if 0 else X[tr][:,c]/X[tr][:,c].std(0),y[tr]).predict_proba(X[te][:,c]/X[tr][:,c].std(0))[:,1]),3)
    print("AX AUC drop>20% 6m: EMA",auc([0,1,2],y),"ATR level",auc([3],y),"ATR rising",auc([4],y),"EMA+ATR",auc([0,1,2,3,4],y)); qs=np.quantile(X[te][:,3],[.25,.5,.75]);b=np.digitize(X[te][:,3],qs); print("AX drop>20% rate by usual ATR quarter",[(round(100*np.median(X[te][b==k][:,3]),1),round(100*y[te][b==k].mean(),1)) for k in range(4)])
    def ev(nm,Z,grp=None):
        ch=y_=0;cnt={k:0 for k in(1,2,3,4)};dd={k:[] for k in cnt};l4=[];ms=0;sh=[];big=0
        for s,a in D.items():
            if grp and s not in grp or Z.get(s) is None:continue
            z=Z[s];A,C,T=a[5],a[4],a[7];la=G[s][4]; lo=int((T<2016).sum());
            if len(A)-max(lo,200)>150: sh.append(sharpe(z,A,max(lo,200),len(A)))
            for j in range(max(200,lo),len(z)):
                y_+=1/52;ch+=z[j]!=z[j-1];cnt[z[j]]+=1
                if j%4==0 and j+26<len(A):dd[z[j]].append(A[j:j+27].min()/A[j]-1<-4*la[j])
            j=max(260,lo)
            while j<len(C):
                w=C[max(0,j-52):j+1];ih=max(0,j-52)+int(np.argmax(w));F=-6.5*la[ih]
                if C[j]/C[ih]-1<=F:
                    big+=1;g4=next((t for t in range(ih,min(len(C),j+40)) if z[t]==4),None)
                    if g4 is None:ms+=1
                    else:l4.append((C[g4]/C[ih]-1)/(-F))
                    j+=78
                else:j+=1
        n=sum(cnt.values());return f"chg/yr {ch/y_:.2f} share {[round(100*cnt[k]/n) for k in cnt]} dropRate(4ATR) {[round(100*np.mean(dd[k])) if dd[k] else None for k in cnt]} bigfalls {big} missed {100*ms/max(big,1):.0f}% warned after {-100*np.median(l4):.0f}% of the fall-size; Sharpe outside stage4 {np.median(sh):.2f}"
    F={s:machine(sc(G[s][0],G[s][2],{}),.2,4) for s in D};A1={s:machine(sc(G[s][1],G[s][2],{}),.2,4) for s in D}
    A2={s:machine(sc(G[s][1],G[s][2],WS["all"]),.2,4) for s in D};BH={s:[2]*len(D[s][4]) for s in D}
    with Pool(4) as p:TU=dict(p.imap_unordered(tune,[(s,G[s][1],G[s][2],D[s][5],D[s][7]) for s in D],chunksize=4))
    ok={s for s in TU if TU[s]};TZ={s:machine(sc(G[s][1],G[s][2],WS[TU[s][0]]),TU[s][1],TU[s][2]) for s in ok}
    for nm,Z in (("buy&hold",BH),("fixed EMA",F),("ATR-scaled EMA",A1),("ATR-scaled EMA+RSI+Fibo+Vol",A2)):
        print("AX ALL",nm,ev(nm,Z))
        for b,g in B.items(): print("AX  ",b,nm,ev(nm,Z,g))
    print("AX --- same",len(ok),"symbols with history before 2016")
    for nm,Z in (("buy&hold",BH),("fixed EMA",F),("ATR-scaled EMA",A1),("tuned on own past",TZ)):print("AX TUNE",nm,ev(nm,Z,ok))
    from collections import Counter;print("AX picked",Counter(v[0] for v in TU.values() if v),Counter(v[1:] for v in TU.values() if v).most_common(9))
    for s in ("NVO","NVDA","XLE","GLD","NEE","BTC-USD"):
        a=D[s];k=-330;f,g,x,atr,la=G[s];print("DAT6",json.dumps({"s":s,"w":[[t]+[round(float(a[q][i]),2) for q in(1,2,3,4)] for i,t in list(enumerate(DT[s]))[k:]],"fix":F[s][k:],"atr":A1[s][k:],"tun":TZ[s][k:] if s in TZ else None,"tp":TU.get(s),"la":round(100*float(la[-1]),2),"now":round(100*float(atr[-1]),2),"sf":round(100*float(sc(f,x,{})[-1])),"sa":round(100*float(sc(g,x,{})[-1]))},separators=(",",":")))
