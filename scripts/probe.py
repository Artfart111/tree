import io,time,json,re,urllib.request,pandas as pd
import fund_scan as f, valuation as va
UA={"User-Agent":"Mozilla/5.0"}
live={r["sym"]:r for r in json.load(open("scripts/live.json"))["rows"]}
seen={h["sym"] for r in live.values() for h in r["holdings"]}
def spdr(s):
    b=urllib.request.urlopen(urllib.request.Request(f"https://www.ssga.com/us/en/intermediary/library-content/products/fund-data/etfs/us/holdings-daily-us-en-{s.lower()}.xlsx",headers=UA),timeout=60).read()
    x=pd.read_excel(io.BytesIO(b),header=None); i=next(k for k in range(15) if "Ticker" in [str(v) for v in x.iloc[k]])
    h=[str(v) for v in x.iloc[i]]; y=x.iloc[i+1:]; y.columns=h
    if s=="XLK": print("HEAD",h,[str(v) for v in x.iloc[:i,1]])
    o=[]
    for _,r in y.iterrows():
        t=str(r["Ticker"]).strip(); w=f.num(r["Weight"])
        if re.fullmatch(r"[A-Z.]{1,6}",t) and w: o.append((t.replace(".","-"),str(r["Name"]),w/100))
    return sorted(o,key=lambda z:-z[2])
t0=time.time(); tnx=[]; m=f.load_macro(); tnx=m["y10"]; out=[]
S={}
for s,_,n in f.SECTORS:
    try: hs=spdr(s)
    except Exception as e: print("FAILSRC",s,repr(e)[:100]); continue
    print("SRC",s,len(hs),[x[0] for x in hs[:17]],"yahoo same10",len({x[0] for x in hs[:10]}&{h["sym"] for h in live[s]["holdings"]}))
    S[s]=[f.stock(a,b,w) for a,b,w in hs[:15]]
print("TIME stocks",round(time.time()-t0))
now=time.time(); med={}
for s in S:
    for h in S[s]: h["loss"]=va.losing_money(h,va.stock_valuation(h,None,now))
new=[]
for s in S:
    meth=va.METHOD.get(s) or va.FORWARD; wpx=f.history(s,"10y","1wk"); dv=f.dividends(s)
    r=[]
    for k in (10,15):
        hs=S[s][:k]; v,p,w=va.fund_valuation(meth,hs,wpx,dv,tnx,now); fu=f.weighted(hs,"fund"); r.append((round(sum(h["weight"] for h in hs)*100),v and round(v),round(fu),f.total(v,{"fund":fu,"emaDistW":live[s]["emaDistW"]})))
        med[(s,k)]=f.median([va.latest_pe(f._STOCKS[h["sym"]]) for h in hs])
    print("FUND",s,"top10",r[0],"top15",r[1],"peerPE",round(med[(s,10)],1),round(med[(s,15)],1))
    for i,h in enumerate(S[s]):
        o=[]
        for k in (10,15):
            v=None if h["loss"] else va.stock_valuation(f._STOCKS[h["sym"]],med[(s,k)],now); o.append(f.total(v,h))
        h["o"]=o
    g=lambda k,j:[h["sym"] for h in S[s][:k] if (h["o"][j] or 0)>=70 and (h["fund"] or 0)>=50]
    print("PICK",s,"70+ in10",g(10,0),"in15",g(15,1),"new5",[(h["sym"],h["o"][1] and round(h["o"][1]),round(h["fund"] or 0),"seen" if h["sym"] in seen else "NEW") for h in S[s][10:15]])
