import json,urllib.request,numpy as np,yfinance as yf
from mx import ema,rsi,machine
from order import ordered
R=json.loads(urllib.request.urlopen("https://raw.githubusercontent.com/Artfart111/tree/fund-data/funds.json").read())["rows"]
def fold(x):
    if (x.index[-1]-x.index[-2]).days<7:
        b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc
        for k,f in (("Close",None),("High",max),("Low",min)):x.iloc[-1,c(k)]=b[k] if f is None else f(x[k].iloc[-1],b[k])
    return x
def stage(x):
    x=fold(x.dropna(subset=["Close"]))
    if len(x)<200:return 0,0
    C=x["Close"].to_numpy(float);L=x["Low"].to_numpy(float);L=np.where(L>0,L,C);H=np.maximum(x["High"].to_numpy(float),C);n=len(C)
    pc=np.r_[C[0],C[:-1]];tr=np.clip(np.maximum(H-L,np.maximum(abs(H-pc),abs(L-pc)))/pc,0,1);cs=np.r_[0,np.cumsum(tr)];la=np.array([(cs[i+1]-cs[max(0,i-155)])/min(i+1,156) for i in range(n)])
    s=ema(C,40);g=ema(C,200);r=rsi(C);sc=np.zeros(n);q=lambda v:max(-1,min(1,v))
    for i in range(53,n):
        m=max(la[i],.004)/.055;t=(20*q((C[i]/s[i]-1)/.15/m)+20*q((s[i]/s[i-13]-1)/.08/m)+10*q((0 if np.isnan(g[i]) else C[i]/g[i]-1)/.25/m))/50
        w=r[max(30,i-260):i];o=q((r[i]-w.mean())/w.std()/1.5) if len(w)>=100 and w.std()>0 else 0;sc[i]=(50*t+15*o)/65
    y=ordered(machine(sc,.2,6),[[0,0,H[i],L[i],C[i]] for i in range(n)],la);return y[-1],next((k for k in range(1,n) if y[-1-k]!=y[-1]),n)
idx={r["sym"]:("^SET50.BK" if r["sym"]=="SET50" else r["sym"]) for r in R}
U=sorted(set(idx.values())|{h["sym"] for r in R for h in r["holdings"]});S={}
for i in range(0,len(U),40):
    d=yf.download(U[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
    for s in U[i:i+40]:
        try:S[s]=stage(d[s])
        except Exception as e:print("FL err",s,repr(e)[:80]);S[s]=(0,0)
g=lambda v:None if v is None else round(v)
A=[]
for r in R:
    A.append(("F",r["sym"],r.get("parent"),r["sector"],g(r["score"]),g(r["val"]),r["dca"],*S[idx[r["sym"]]]))
    for h in r["holdings"]:A.append(("S",h["sym"],r["sym"],r["sector"],g(h["score"]),g(h["val"]),h["dca"],*S[h["sym"]]))
for i in range(0,len(A),25):print("FLT",json.dumps(A[i:i+25],ensure_ascii=False))
