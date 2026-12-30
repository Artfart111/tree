import json,numpy as np,yfinance as yf
from multiprocessing import Pool
from bx import feats
from mx import machine,names
import bx
NEW=("AAPL","JPM","QQQ","PFE","CPALL.BK");OLD=("MDLZ","SCHD","TLT","TSLA","PTT.BK","NVO","NVDA","XLE","NEE","GLD","BTC-USD")
def fold(x):
    if (x.index[-1]-x.index[-2]).days<7:
        b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc
        for k,f in (("Close",None),("Adj Close",None),("High",max),("Low",min)):x.iloc[-1,c(k)]=b[k] if f is None else f(x[k].iloc[-1],b[k])
    return x
def test(z,A,lo):
    p=np.array([0. if v==4 else 1. for v in z])[lo:-1];r=np.diff(np.log(A[lo:]));o=[]
    for q in (np.ones(len(r)),p):
        e=np.exp(np.cumsum(q*r));y=len(r)/52;pk=np.maximum.accumulate(np.r_[1,e]);o.append((round(100*(e[-1]**(1/y)-1),1),round(100*(np.r_[1,e]/pk-1).min())))
    return o
if __name__=="__main__":
    J=[];DT={};U=list(dict.fromkeys(names+list(NEW)+list(OLD)))
    for i in range(0,len(U),40):
        d=yf.download(U[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in U[i:i+40]:
            try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1998"]
            except Exception:continue
            if len(x)<330:continue
            x=fold(x);J.append((s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy()));DT[s]=[int(t.timestamp()) for t in x.index]
    with Pool(4) as p:G={r[0]:r[1:] for r in p.imap_unordered(feats,J,chunksize=2)}
    D={a[0]:a for a in J};Z={}
    for h in (3,4,5,6,8):Z[h]={s:machine((50*g[0][40]+15*g[2]["rsiA"])/65,.2,h) for s,g in G.items()}
    for h in Z:
        ch=y=big=ms=0;l4=[];fl=[];im=[];dm=[]
        for s,a in D.items():
            z=Z[h][s];A,C,T=a[5],a[4],a[7];la=G[s][3];lo=max(200,int((T<2016).sum()));k=sum(z[j]!=z[j-1] for j in range(lo,len(z)));ch+=k;y+=(len(z)-lo)/52;fl.append(k/((len(z)-lo)/52))
            if len(A)-lo>260:t=test(z,A,lo);im.append(t[1][0]-t[0][0]);dm.append(t[1][1]-t[0][1])
            j=max(260,lo)
            while j<len(C):
                ih=max(0,j-52)+int(np.argmax(C[max(0,j-52):j+1]));K=-6.5*la[ih]
                if C[j]/C[ih]-1<=K:
                    big+=1;g=next((t for t in range(ih,min(len(C),j+40)) if z[t]==4),None)
                    if g is None:ms+=1
                    else:l4.append(C[g]/C[ih]-1)
                    j+=78
                else:j+=1
        print("CX hold",h,"symbols",len(D),f"chg/yr {ch/y:.2f} | share flipping >2.5/yr {100*np.mean(np.array(fl)>2.5):.0f}% | missed {ms}/{big} | price already down {-100*np.median(l4):.0f}% | out in stage4 vs hold: return/yr {np.median(im):+.1f} better in {100*np.mean(np.array(im)>0):.0f}% , max fall {np.median(dm):+.0f} pts")
    for s in NEW+OLD:
        if s not in D:print("CX no",s);continue
        a=D[s];n=len(a[4]);lo=max(200,int((a[7]<2016).sum()));print("CX SYM",s,"5y flips h4",sum(Z[4][s][j]!=Z[4][s][j-1] for j in range(n-260,n)),"h6",sum(Z[6][s][j]!=Z[6][s][j-1] for j in range(n-260,n)),"now h4",Z[4][s][-1],"h6",Z[6][s][-1],"since2016 (ret/yr,maxfall) hold",test(Z[6][s],a[5],lo)[0],"out-in-4 h6",test(Z[6][s],a[5],lo)[1],"h4",test(Z[4][s],a[5],lo)[1])
        if s in NEW:
            EM,b,F,la,pro=G[s];k=-330;print("DAT9",json.dumps({"s":s,"w":[[t]+[round(float(a[q][i]),2) for q in(1,2,3,4)] for i,t in list(enumerate(DT[s]))[k:]],"z":Z[6][s][k:],"z4":Z[4][s][k:],"pro":pro,"now":{"EMA":round(100*float(EM[40][-1])),"RSI":round(100*float(F["rsiA"][-1])),"Vol":round(100*float(F["volA"][-1]))}},separators=(",",":")))
