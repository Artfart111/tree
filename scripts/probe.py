import io,time,collections,requests,re,json,yfinance as yf,pandas as pd,stage as stages
t=requests.get("https://www.nasdaqtrader.com/dynamic/SymDir/nasdaqtraded.txt",headers={"User-Agent":"Mozilla/5.0"},timeout=60).text
d=pd.read_csv(io.StringIO(t),sep="|",keep_default_na=False); d=d[(d["ETF"]=="Y")&(d["Test Issue"]=="N")]
names=dict(zip(d["Symbol"],d["Security Name"]))
bad=re.compile(r"\b[-+]?[1-4](\.\d+)?[xX]\b|Ultra|Leverag|Inverse|Bear|\bShort\b(?!.*(Term|Duration|Maturity))")
S=[s for s in names if s and not bad.search(names[s])]
def dca(b):
    if len(b)<201: return False
    k=2/201; e=p=sum(x[2] for x in b[:200])/200
    for x in b[200:]: p,e=e,x[2]*k+e*(1-k)
    return any(l<=v<=h for (h,l,_),v in zip(b[-2:],(p,e))) and abs(b[-1][2]/e-1)<=.05
t0=time.time(); out=[]; err=0
for i in range(0,len(S),200):
    x=yf.download(S[i:i+200],period="max",interval="1wk",group_by="ticker",threads=True,progress=False,auto_adjust=False)
    for s in S[i:i+200]:
        try:
            y=x[s].dropna(subset=["High","Low","Close"])
            if len(y)<200: continue
            v=float((y["Close"]*y["Volume"]).tail(13).mean()/5)
            if v<5e6: continue
            b=stages.fold_live(list(y.index),[(float(a),float(q),float(c)) for a,q,c in zip(y["High"],y["Low"],y["Close"])])
            out.append((s,stages.stage(b),dca(b),round(b[-1][2],2),round(v/1e6,1)))
        except Exception as e: err+=1
print("ZZ secs",round(time.time()-t0),"n",len(out),"err",err,collections.Counter(o[1] for o in out),"dca",sum(o[2] for o in out),"s1+dca",sum(o[2] and o[1]==1 for o in out))
for o in sorted([o for o in out if o[1]==1],key=lambda o:-o[4]): print("ZZ1",*o,"|",names[o[0]][:70])
print("ZZ main",[o[:3] for o in out if o[0] in ("VOO","SPYI","DIVO","XLP","XLE","TLT","SCHD","IBIT","GLD","XLV")])
