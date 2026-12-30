import json,time,numpy as np,yfinance as yf
from multiprocessing import Pool
from collections import Counter
from sklearn.metrics import roc_auc_score
from sklearn.linear_model import LogisticRegression
from tmp_mx import ema,rsi,machine,names,WV
from tmp_ew import zig,counts,N
P=(20,30,40,60)
def zrel(x,i,w=260):
    q=x[max(30,i-w):i]
    if len(q)<100 or q.std()==0: return 0.
    return (x[i]-q.mean())/q.std()
def sharpe(z,A,lo,hi):
    p=np.array([0 if v==4 else 1 for v in z]);x=(p[:-1]*np.diff(np.log(A)))[lo:hi-1];return float(x.mean()/x.std()*52**.5) if len(x)>50 and x.std()>0 else 0.
def feats(a):
    s,O,H,L,C,A,V,T=a;n=len(C);L=np.where(L>0,L,C);H=np.maximum(H,C);R=rsi(C)
    pc=np.concatenate([[C[0]],C[:-1]]);tr=np.clip(np.maximum(H-L,np.maximum(abs(H-pc),abs(L-pc)))/pc,0,1);la=np.array([tr[max(0,i-155):i+1].mean() for i in range(n)]);e200=ema(C,200)
    m=np.maximum(la,.004)/.055;EM={}
    for p in P:
        e=ema(C,p);d=np.zeros(n)
        k=(p/40)**.5;w=max(6,round(13*p/40))
        for i in range(max(53,p+w),n):
            q=C[i]/e200[i]-1 if not np.isnan(e200[i]) else 0
            d[i]=(20*np.clip((C[i]/e[i]-1)/.15/m[i]/k,-1,1)+20*np.clip((e[i]/e[i-w]-1)/.08/m[i]/k,-1,1)+10*np.clip(q/.25/m[i],-1,1))/50
        EM[p]=d
    hi=int((T<2016).sum());best=40
    if hi>420: best=max(P,key=lambda p:sharpe(machine(EM[p],.2,4),A,200,hi))
    F=dict(rsi=np.clip((R-50)/20,-1,1),rsiA=np.zeros(n),fib=np.zeros(n),fibA=np.zeros(n),vol=np.zeros(n),volA=np.zeros(n),ell=np.zeros(n),ellA=np.zeros(n));r=np.sign(np.diff(C,prepend=C[0]));vb=np.zeros(n);rl=ra=0.;pro={}
    W=[[0,O[i],H[i],L[i],C[i]] for i in range(n)];typ=.5
    for i in range(53,n):
        vv=V[i-25:i+1];t=vv.sum();vb[i]=(vv*r[i-25:i+1]).sum()/t if t>0 else 0;F["vol"][i]=np.clip(vb[i]/.3,-1,1);F["volA"][i]=np.clip(zrel(vb,i)/1.5,-1,1);F["rsiA"][i]=np.clip(zrel(R,i)/1.5,-1,1)
        b=max(0,i-259);ih=b+int(np.argmax(H[b:i+1]));ll=L[b:ih+1].min();dep=(H[ih]-C[i])/(H[ih]-ll) if H[ih]>ll*1.1 else .5;F["fib"][i]=np.clip(1-2*dep,-1,1)
        if i%4==0 and i>150:
            a0=max(0,i-470);ww=W[a0:i+1];th=float(np.clip(3.3*la[i],.05,.45))
            for key,tt in (("l",.18),("a",th)):
                Z=zig(ww,tt);q=counts(Z,len(ww)) if len(Z)>3 else [];v=0. if not q else WV[N[len(q[0][2])-1]]*(1 if q[0][1]>0 else -1)
                if key=="l":rl=v
                else:ra=v;za=Z
            # how deep this one usually pulls back before going on to a new high (only finished ones)
            D=[(y[1]-z[1])/(y[1]-x[1]) for x,y,z,u in zip(za,za[1:],za[2:],za[3:]) if x[2]==-1 and u[1]>y[1] and y[1]>x[1]]
            typ=float(np.clip(np.quantile(D,.75),.25,.9)) if len(D)>=3 else .5
            hs=[p for p in za if p[2]==1];base=None
            if hs:
                hp=max(hs[-2:],key=lambda p:p[1]);lows=[p for p in za if p[2]==-1 and p[0]<hp[0]];base=(hp[1],lows[-1][1] if lows else min(q[3] for q in ww[:hp[0]+1]))
        if i>154 and base and base[0]>base[1]:F["fibA"][i]=np.clip(1-max(0,(base[0]-C[i])/(base[0]-base[1]))/typ,-1,1)
        F["ell"][i]=rl;F["ellA"][i]=ra
    q=R[-260:];pro=dict(ema=best*5,atr=round(100*float(la[-1]),1),rsiLo=round(float(np.quantile(q,.1))),rsiHi=round(float(np.quantile(q,.9))),rsi=round(float(R[-1])),fib=round(100*typ),wave=round(100*float(np.clip(3.3*la[-1],.05,.45))))
    return s,EM,best,F,la,pro
if __name__=="__main__":
    J=[];DT={}
    for i in range(0,len(names),40):
        d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in names[i:i+40]:
            try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1998"]
            except Exception:continue
            if len(x)<330:continue
            if (x.index[-1]-x.index[-2]).days<7:
                b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc;x.iloc[-1,c("Close")]=b["Close"];x.iloc[-1,c("Adj Close")]=b["Adj Close"];x.iloc[-1,c("High")]=max(x["High"].iloc[-1],b["High"]);x.iloc[-1,c("Low")]=min(x["Low"].iloc[-1],b["Low"])
            J.append((s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy()));DT[s]=[int(t.timestamp()) for t in x.index]
    t0=time.time()
    with Pool(4) as p:G={r[0]:r[1:] for r in p.imap_unordered(feats,J,chunksize=2)}
    D={a[0]:a for a in J};print("BX symbols",len(D),"time",round(time.time()-t0),"own EMA picked (days)",Counter(5*g[1] for g in G.values()))
    def mk(own,fs,w=15):
        Z={}
        for s,(EM,b,F,la,_) in G.items():
            sc=50*EM[b if own else 40];t=50
            for f in fs:sc=sc+w*F[f];t+=w
            Z[s]=machine(sc/t,.2,4)
        return Z
    base=mk(False,())
    X={k:[] for k in("ema","rsi","rsiA","fib","fibA","vol","volA","ell","ellA")};y=[];yr=[];dr=[]
    for s,a in D.items():
        z=base[s];T=a[7];nx=[None]*len(z);q=None
        for j in range(len(z)-2,-1,-1):
            if z[j+1]!=z[j]:q=z[j+1]
            nx[j]=q
        for j in range(200,len(z)-1,4):
            if z[j]==3 and nx[j] in(2,4):
                for k in X:X[k].append(G[s][0][40][j] if k=="ema" else G[s][2][k][j])
                y.append(nx[j]==4);yr.append(T[j])
    y=np.array(y);yr=np.array(yr);X={k:np.array(v) for k,v in X.items()};te=yr>=2016;tr=yr<2015
    print("BX AUC stage3->4 single",{k:round(roc_auc_score(y[te],-X[k][te]),3) for k in X})
    A=lambda ks:round(roc_auc_score(y[te],LogisticRegression().fit(np.c_[tuple(X[k][tr] for k in ks)],y[tr]).predict_proba(np.c_[tuple(X[k][te] for k in ks)])[:,1]),3)
    print("BX AUC combined",{"ema":A(["ema"]),"ema+4 fixed":A(["ema","rsi","fib","vol","ell"]),"ema+4 own":A(["ema","rsiA","fibA","volA","ellA"])})
    def ev(nm,Z):
        ch=y_=big=ms=0;l4=[];sh=[];dd={k:[] for k in(1,2,3,4)}
        for s,a in D.items():
            z=Z[s];AA,C,T=a[5],a[4],a[7];la=G[s][3];lo=max(200,int((T<2016).sum()))
            if len(AA)-lo>150:sh.append(sharpe(z,AA,lo,len(AA)))
            for j in range(lo,len(z)):
                y_+=1/52;ch+=z[j]!=z[j-1]
                if j%4==0 and j+26<len(AA):dd[z[j]].append(AA[j:j+27].min()/AA[j]-1<-4*la[j])
            j=max(260,lo)
            while j<len(C):
                ih=max(0,j-52)+int(np.argmax(C[max(0,j-52):j+1]));K=-6.5*la[ih]
                if C[j]/C[ih]-1<=K:
                    big+=1;g=next((t for t in range(ih,min(len(C),j+40)) if z[t]==4),None)
                    if g is None:ms+=1
                    else:l4.append((C[g]/C[ih]-1)/(-K))
                    j+=78
                else:j+=1
        print("BX STAGE",f"{nm:34s} chg/yr {ch/y_:.2f} | big falls {big} missed {ms} ({100*ms/big:.1f}%) | warned after {-100*np.median(l4):.0f}% | 6m drop by stage {[round(100*np.mean(dd[k]),1) for k in dd]} | sharpe {np.median(sh):.2f}")
    for nm,own,fs in (("EMA200 + ATR",0,()),("own EMA length + ATR",1,()),("+ own RSI",0,("rsiA",)),("+ own Fibo",0,("fibA",)),("+ own volume",0,("volA",)),("+ own-size Elliott",0,("ellA",)),("+ own RSI Fibo Vol",0,("rsiA","fibA","volA")),("+ all own",0,("rsiA","fibA","volA","ellA")),("own EMA + all own",1,("rsiA","fibA","volA","ellA"))):ev(nm,mk(own,fs))
    ALL=mk(1,("rsiA","fibA","volA","ellA"))
    for s in ("GLD","XLE","NEE","NVO","NVDA","BTC-USD"):
        a=D[s];EM,b,F,la,pro=G[s];k=-330
        print("DAT7",json.dumps({"s":s,"w":[[t]+[round(float(a[q][i]),2) for q in(1,2,3,4)] for i,t in list(enumerate(DT[s]))[k:]],"base":base[s][k:],"all":ALL[s][k:],"pro":pro,"now":{"EMA":round(100*float(EM[b][-1])),"RSI":round(100*float(F["rsiA"][-1])),"Fibo":round(100*float(F["fibA"][-1])),"Vol":round(100*float(F["volA"][-1])),"Elliott":round(100*float(F["ellA"][-1]))}},separators=(",",":")))
