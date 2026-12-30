import numpy as np,yfinance as yf
from multiprocessing import Pool
from tmp_bx import feats
from tmp_mx import machine,names
from tmp_order import ordered
def fold(x):
    if (x.index[-1]-x.index[-2]).days<7:
        b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc
        for k,f in (("Close",None),("Adj Close",None),("High",max),("Low",min)):x.iloc[-1,c(k)]=b[k] if f is None else f(x[k].iloc[-1],b[k])
    return x
if __name__=="__main__":
    J=[];U=list(dict.fromkeys(names+["NVO","KBANK.BK"]))
    for i in range(0,len(U),40):
        d=yf.download(U[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in U[i:i+40]:
            try:x=d[s].dropna(subset=["Close"])
            except Exception:continue
            if len(x)<200:continue
            x=fold(x);J.append((s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy()))
    with Pool(4) as p:G={r[0]:r[1:] for r in p.imap_unordered(feats,J,chunksize=2)}
    with open("parity.txt","w") as f:
        for a in J:
            s=a[0];EM,b,F,la,pro=G[s];z=machine((50*EM[40]+15*F["rsiA"])/65,.2,6);n=len(z)
            lo=np.where(a[3]>0,a[3],a[4]);hi=np.maximum(a[2],a[4]);y=ordered(z,[[0,0,hi[i],lo[i],a[4][i]] for i in range(n)],la)
            f.write(s+"|"+";".join(",".join(repr(float(a[q][i])) for q in(1,2,3,4,6)) for i in range(n))+"|"+"".join(str(v or 0) for v in y)+f"|{la[-1]:.6f}\n")
