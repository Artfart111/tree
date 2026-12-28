import json,statistics as st,yfinance as yf,time
S=json.load(open("scripts/syms.json")); now=[]
def run(names,lab):
    ev={k:[] for k in("touch","above","below")}; allr=[]; n=0; per=[]
    for i in range(0,len(names),40):
        d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False,threads=True)
        for s in names[i:i+40]:
            try: x=d[s].dropna(subset=["Close"])
            except Exception: continue
            x=x[x.index>="1995"]
            c=[float(v) for v in x["Close"]];a=[float(v) for v in x["Adj Close"]];l=[float(v) for v in x["Low"]];h=[float(v) for v in x["High"]]
            if len(c)<320: continue
            n+=1; e=c[0]; E=[]
            for v in c: e+=(v-e)*2/201; E.append(e)
            last=-99; t=lambda i:l[i]<=E[i]<=h[i]
            if t(len(c)-1) or t(len(c)-2): now.append(s)
            for i in range(200,len(c)-52):
                f=a[i+52]/a[i]-1; dd=min(a[i:i+53])/a[i]-1; allr.append((f,dd))
                if t(i):
                    if i-last>8:
                        up=sum(c[j]>E[j] for j in range(i-13,i))>=10
                        ev["touch"].append((f,dd)); ev["above" if up else "below"].append((f,dd))
                    last=i
    def show(k,z):
        f=sorted(q[0] for q in z)
        if f: print("BT",lab,k,"n",len(f),"median1y",round(100*st.median(f),1),"mean",round(100*st.mean(f),1),"win%",round(100*sum(q>0 for q in f)/len(f)),"worst10%",round(100*f[len(f)//10]),"median maxdrop",round(100*st.median(q[1] for q in z),1),"drop>20%:",round(100*sum(q[1]<-.2 for q in z)/len(z)))
    print("BT",lab,"symbols",n); show("anyweek",allr)
    for k in ev: show(k,ev[k])
F=[s for s in S["funds"] if s not in("SET50","BTC-USD","GLD")]
run(F,"ETF"); run(["GLD","GC=F"],"GOLD"); run(["BTC-USD"],"BTC"); run(S["stocks"],"STOCK"); print("BT NOW",len(set(now)),sorted(set(now)))
