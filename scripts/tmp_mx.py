import json,time,math,statistics as st,numpy as np,yfinance as yf
from multiprocessing import Pool
from tmp_ew import zig,counts,N
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import roc_auc_score
S=json.load(open("scripts/syms.json")); names=S["stocks"]+S["funds"]
def ema(c,p):
    k=2/(p+1); o=np.full(len(c),np.nan)
    if len(c)<p: return o
    e=c[:p].mean(); o[p-1]=e
    for i in range(p,len(c)): e=c[i]*k+e*(1-k); o[i]=e
    return o
def rsi(c,p=14):
    o=np.full(len(c),50.); u=d=0
    for i in range(1,len(c)):
        x=c[i]-c[i-1]; a=1/min(i,p); u=u*(1-a)+max(x,0)*a; d=d*(1-a)+max(-x,0)*a; o[i]=100*u/(u+d) if u+d else 50
    return o
WV={"1":.5,"2":-.2,"3":1,"4":0,"5":.5,"a":-1,"b":-.2,"c":-.7,"0":0}
def feats(a):
    s,O,H,L,C,A,V,T=a; n=len(C); L=np.where(L>0,L,C); H=np.maximum(H,C); e40=ema(C,40); e200=ema(C,200); R=rsi(C); F={}
    d=np.full(n,0.); sl=np.zeros(n); lw=np.zeros(n); fib=np.zeros(n); vol=np.zeros(n); ell=np.zeros(n)
    r=np.sign(np.diff(C,prepend=C[0]))
    w=[[0,O[i],H[i],L[i],C[i]] for i in range(n)]; last=0.
    for i in range(53,n):
        d[i]=np.clip((C[i]/e40[i]-1)/.15,-1,1); sl[i]=np.clip((e40[i]/e40[i-13]-1)/.08,-1,1) if not np.isnan(e40[i-13]) else 0
        if not np.isnan(e200[i]): lw[i]=np.clip((C[i]/e200[i]-1)/.25,-1,1)
        f=max(0,i-259); ih=f+int(np.argmax(H[f:i+1])); ll=L[f:ih+1].min(); dep=(H[ih]-C[i])/(H[ih]-ll) if H[ih]>ll*1.1 else .5
        fib[i]=np.clip(1-2*dep,-1,1); vv=V[i-25:i+1]; tot=vv.sum(); vol[i]=np.clip((vv*r[i-25:i+1]).sum()/tot/.3,-1,1) if tot>0 else 0
        if i%4==0 and i>150:
            a0=max(0,i-470); ww=w[a0:i+1]; P=zig(ww,.18); q=counts(P,len(ww)) if len(P)>3 else []
            last=0. if not q else WV[N[len(q[0][2])-1]]*(1 if q[0][1]>0 else -1)
        ell[i]=last
    return s,dict(d=d,sl=sl,lw=lw,fib=fib,rsi=np.clip((R-50)/20,-1,1),vol=vol,ell=ell)
def machine(sc,T,hold):
    out=[None]*len(sc); cur=cand=None;k=0
    for i in range(60,len(sc)):
        raw=2 if sc[i]>T else 4 if sc[i]<-T else 0; want=raw or {2:3,3:3,4:1,1:1,None:3}[cur]
        if want==cur:cand=None;k=0
        else:
            if want==cand:k+=1
            else:cand=want;k=1
            if k>=hold or cur is None:cur=want;cand=None;k=0
        out[i]=cur
    return out
def emast(C):
    m=ema(C,40); out=[None]*len(C); cur=cand=None;k=0
    for i in range(60,len(C)):
        s=m[i]/m[i-13]-1; q=C[i]/m[i]-1; raw=2 if q>.03 and s>.02 else 4 if q<-.03 and s<-.02 else 0; want=raw or {2:3,3:3,4:1,1:1,None:1 if s<=0 else 3}[cur]
        if want==cur:cand=None;k=0
        else:
            if want==cand:k+=1
            else:cand=want;k=1
            if k>=6 or cur is None:cur=want;cand=None;k=0
        out[i]=cur
    return out
if __name__=="__main__":
    J=[]
    for i in range(0,len(names),40):
        d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in names[i:i+40]:
            try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1998"]
            except Exception:continue
            if len(x)<330:continue
            if (x.index[-1]-x.index[-2]).days<7: 
                b=x.iloc[-1]; x=x.iloc[:-1].copy(); x.iloc[-1,x.columns.get_loc("Close")]=b["Close"]; x.iloc[-1,x.columns.get_loc("High")]=max(x["High"].iloc[-1],b["High"]); x.iloc[-1,x.columns.get_loc("Low")]=min(x["Low"].iloc[-1],b["Low"])
            J.append((s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy()))
    t0=time.time()
    with Pool(4) as p: G=dict(p.imap_unordered(feats,J,chunksize=2))
    print("MX symbols",len(J),"feature time",round(time.time()-t0))
    D={a[0]:a for a in J}; K=("d","sl","lw","fib","rsi","vol","ell"); X=[];yd=[];yr=[];X3=[];y3=[];yr3=[];fr=[]
    base={s:emast(D[s][4]) for s in D}
    for s,a in D.items():
        A=a[5]; T=a[7]; f=G[s]; z=base[s]; q=None; nx=[None]*len(z)
        for j in range(len(z)-2,-1,-1):
            if z[j+1]!=z[j]:q=z[j+1]
            nx[j]=q
        for j in range(200,len(A)-1,4):
            v=[f[k][j] for k in K]
            if j+26<len(A): X.append(v);yd.append(A[j:j+27].min()/A[j]-1<-.2);fr.append(A[j+26]/A[j]-1);yr.append(T[j])
            if z[j]==3 and nx[j] in(2,4): X3.append(v);y3.append(nx[j]==4);yr3.append(T[j])
    X,yd,yr,X3,y3,yr3,fr=map(np.array,(X,yd,yr,X3,y3,yr3,fr)); sets={"EMA":(0,1,2),"EMA+Fibo":(0,1,2,3),"EMA+RSI":(0,1,2,4),"EMA+Vol":(0,1,2,5),"EMA+Elliott":(0,1,2,6),"all":(0,1,2,3,4,5,6)}
    for lab,x,y,t in (("stage3->4",X3,y3,yr3),("drop>20% in 6m",X,yd,yr),("6m return<0",X,fr<0,yr)):
        tr,te=t<2015,t>=2016
        print("MX AUC",lab,"train",tr.sum(),"test",te.sum(),"rate",round(y[te].mean(),3),{n:round(roc_auc_score(y[te],LogisticRegression(max_iter=500).fit(x[tr][:,c],y[tr]).predict_proba(x[te][:,c])[:,1]),3) for n,c in sets.items()},"single",{k:round(roc_auc_score(y[te],-x[te][:,i]),3) for i,k in enumerate(K)})
    def score(f,w): return sum(w[k]*f[k] for k in w)/sum(w.values())
    W5=dict(d=20,sl=20,lw=10,fib=15,rsi=15,vol=10,ell=10); WE=dict(d=20,sl=20,lw=10); WNoE={k:v for k,v in W5.items() if k!="ell"}
    def evalz(nm,Z):
        ch=yrs=0;dd={k:[] for k in(1,2,3,4)};fw={k:[] for k in(1,2,3,4)};lag3=[];lag4=[];miss=0
        for s,a in D.items():
            z=Z[s];A=a[5];C=a[4];H=a[2];T=a[7]
            for j in range(200,len(z)):
                if T[j]<2016:continue
                yrs+=1/52;ch+=z[j]!=z[j-1]
                if j%4==0 and j+26<len(A):dd[z[j]].append(A[j:j+27].min()/A[j]-1<-.2);fw[z[j]].append(A[j+26]/A[j]-1)
            j=260  # big declines: >=35% below the 1-year high, first time; how far down when the warning came
            while j<len(C):
                hi=C[max(0,j-52):j+1].max()
                if T[j]>=2016 and C[j]/hi-1<=-.35:
                    ih=max(0,j-52)+int(np.argmax(C[max(0,j-52):j+1])); g3=next((t for t in range(ih,min(len(C),j+52)) if z[t] in(3,4)),None);g4=next((t for t in range(ih,min(len(C),j+52)) if z[t]==4),None)
                    if g3 is not None:lag3.append(C[g3]/C[ih]-1)
                    if g4 is not None:lag4.append(C[g4]/C[ih]-1)
                    else:miss+=1
                    j+=78
                else:j+=1
        n=sum(map(len,dd.values()));print("MX STAGE",nm,"chg/yr",round(ch/yrs,2),{k:(f"{100*len(dd[k])/n:.0f}%","dd",round(100*np.mean(dd[k])),"6m",round(100*np.median(fw[k]),1)) for k in dd},"big falls",len(lag4)+miss,"at S3",round(100*np.median(lag3)),"at S4",round(100*np.median(lag4)),"missed",miss)
    evalz("EMA rule now",base)
    Z5=None
    for nm,w in (("5-in-1",W5),("EMA score only",WE),("5-in-1 no Elliott",WNoE)):
        for T,h in ((.15,3),(.2,4),(.25,6)):
            Z={s:machine(score(G[s],w),T,h) for s in D}; evalz(f"{nm} T{T} h{h}",Z)
            if nm=="5-in-1" and T==.2:Z5=Z
    for s in ("NVO","NVDA","XLE","NEE"):
        f=G[s];sc=score(f,W5);print("DAT5",json.dumps({"s":s,"z":Z5[s][-330:],"b":base[s][-330:],"sc":[round(100*float(v)) for v in sc[-330:]],"now":{k:round(100*float(f[k][-1])) for k in K}},separators=(",",":")))
