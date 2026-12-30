import json,numpy as np,yfinance as yf
from multiprocessing import Pool
from bx import feats
from mx import machine,names
from order import ordered,runs
TEN=("AMZN","GOOGL","META","WMT","JNJ","AMD","XLV","VNQ","EWJ","KBANK.BK")
def fold(x):
    if (x.index[-1]-x.index[-2]).days<7:
        b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc
        for k,f in (("Close",None),("Adj Close",None),("High",max),("Low",min)):x.iloc[-1,c(k)]=b[k] if f is None else f(x[k].iloc[-1],b[k])
    return x
if __name__=="__main__":
    J=[];DT={};U=list(dict.fromkeys(names+list(TEN)))
    for i in range(0,len(U),40):
        d=yf.download(U[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
        for s in U[i:i+40]:
            try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1998"]
            except Exception:continue
            if len(x)<260:continue
            x=fold(x);J.append((s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy()));DT[s]=[int(t.timestamp()) for t in x.index]
    with Pool(4) as p:G={r[0]:r[1:] for r in p.imap_unordered(feats,J,chunksize=2)}
    bad=[];diff=[];now={1:0,2:0,3:0,4:0};cnt=[]
    for a in J:
        s=a[0];EM,b,F,la,pro=G[s];z=machine((50*EM[40]+15*F["rsiA"])/65,.2,6);w=[[DT[s][i]]+[float(a[q][i]) for q in(1,2,3,4)] for i in range(len(z))]
        for r in w:
            if r[3]<=0:r[3]=min(r[1],r[4])
        y=ordered(z,w,la);r=[v[0] for v in runs(y)]
        if any(q!=p%4+1 for p,q in zip(r,r[1:])):bad.append((s,r[-8:]))
        if y[-1]!=z[-1]:diff.append((s,z[-1],y[-1]))
        now[y[-1]]+=1;cnt.append((len(r)-1)/(len(z)/52))
        if s in TEN:k=-700;print("DATA",json.dumps({"s":s,"w":[[q[0]]+[round(v,2) for v in q[1:]] for q in w[k:]],"z":z[k:],"la":[round(float(v),4) for v in la[k:]],"pro":pro,"now":{"EMA":round(100*float(EM[40][-1])),"RSI":round(100*float(F["rsiA"][-1])),"Vol":round(100*float(F["volA"][-1]))}},separators=(",",":")))
    print("EX symbols",len(J),"out of order",len(bad),bad[:8],"| shown differs from live",len(diff),diff[:12],"| now",now,"| changes per year in band",round(float(np.mean(cnt)),2))
