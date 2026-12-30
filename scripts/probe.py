import json,numpy as np,yfinance as yf
from bx import feats
from mx import machine
for s in ("MDLZ","SCHD","TLT","TSLA","PTT.BK"):
    x=yf.Ticker(s).history(period="max",interval="1wk",auto_adjust=False).dropna(subset=["Close"]);x=x[x.index>="1998"]
    if (x.index[-1]-x.index[-2]).days<7:
        b=x.iloc[-1];x=x.iloc[:-1].copy();c=x.columns.get_loc;x.iloc[-1,c("Close")]=b["Close"];x.iloc[-1,c("Adj Close")]=b["Adj Close"];x.iloc[-1,c("High")]=max(x["High"].iloc[-1],b["High"]);x.iloc[-1,c("Low")]=min(x["Low"].iloc[-1],b["Low"])
    a=(s,*(x[k].to_numpy(float) for k in ("Open","High","Low","Close","Adj Close")),np.nan_to_num(x["Volume"].to_numpy(float)),x.index.year.to_numpy())
    _,EM,best,F,la,pro=feats(a);sc=(50*EM[40]+15*F["rsiA"])/65;z=machine(sc,.2,4);k=-330
    print("DAT8",json.dumps({"s":s,"w":[[int(x.index[i].timestamp())]+[round(float(a[q][i]),2) for q in(1,2,3,4)] for i in range(len(x))[k:]],"z":z[k:],"pro":pro,"sc":round(100*float(sc[-1])),"ch":sum(z[i]!=z[i-1] for i in range(len(z)-260,len(z))),"now":{"EMA":round(100*float(EM[40][-1])),"RSI":round(100*float(F["rsiA"][-1])),"Vol":round(100*float(F["volA"][-1]))}},separators=(",",":")))
