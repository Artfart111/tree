import json,time,math,collections
import fund_scan as f, valuation as va, yfinance as yf
Y=va.YEAR; R={r["sym"]:r for r in json.load(open("scripts/live.json"))["rows"]}
G={"DIV":["SCHD","VYM","VIG","HDV","VYMI","VNQ"],"INTL":["VEA","VWO"]+[c[0] for c in f.COUNTRIES if c[0]!="SET50"],"SECTOR":[s[0] for s in f.SECTORS]}
def px(s,adj):
    for _ in range(3):
        c=yf.Ticker(s).history(period="max",interval="1wk",auto_adjust=adj)["Close"].dropna()
        if len(c): return [(t.timestamp(),float(v)) for t,v in c.items()]
        time.sleep(2)
    return []
key=lambda t: round(t/(28*86400))
D={}
for g in G:
    for s in G[g]:
        p,a,dv=px(s,False),px(s,True),f.dividends(s); ys=[(t,y) for t,y in va.yield_series(p,dv) if y>0]
        adj={key(t):v for t,v in a}; now={};old={};ok={};rat={}
        for i,(t,y) in enumerate(ys):
            u=va.usable_yield(ys[:i+1],t)
            w=[v for tt,v in ys[:i+1] if tt>=t-5*Y]
            if not u or len(w)<36: continue
            m=sum(w)/len(w); k=key(t); rat[k]=y/m
            now[k]=100*f.clamp01((y/m-0.8)/0.4)
            o=va.own_score(ys[:i+1],u,t,high_is_cheap=True)[0]
            if o is not None: old[k]=o
            q=[x for x in dv if x[0]<=t]; last=q[-1][0]
            a1=sum(v for d,v in q if d>last-340*86400); a0=sum(v for d,v in q if last-705*86400<d<=last-340*86400); a3=[sum(v for d,v in q if last-(j+1)*365.25*86400+25*86400<d<=last-j*365.25*86400+(25*86400 if j else 0)) for j in range(4)]
            ok[k]= a0>0 and a1>=0.95*a0 and (a3[3]<=0 or a3[0]>=a3[3])
        D[s]=dict(adj=adj,now=now,old=old,ok=ok,rat=rat)
        k=max(rat) if rat else None; r=R[s]
        print("NOW",g,s,"yield",None if not ys else round(ys[-1][1]*100,2),"ratio",k and round(rat[k],2),"dyt",k and round(now[k]),"old",old.get(k) and round(old[k]),"sustain",ok.get(k),"val",r["val"] and round(r["val"]),"n",len(rat))
fw=lambda s,k,n:(lambda a:(a[k+n]/a[k])**(13/n)-1 if k in a and k+n in a else None)(D[s]["adj"])
def avg(v): return f"{100*sum(v)/len(v):+5.1f}% loss {100*sum(x<0 for x in v)/len(v):3.0f}% n{len(v):4}" if v else "-"
for g in G:
    print("\n##",g)
    for n,lab in ((13,"1y"),(39,"3y")):
        base=collections.defaultdict(list)
        for s in G[g]:
            for k in D[s]["now"]:
                x=fw(s,k,n)
                if x is not None: base[s].append(x)
        mean={s:sum(v)/len(v) for s,v in base.items()}
        for nm in ("now","old"):
            b=collections.defaultdict(list);ex=collections.defaultdict(list)
            for s in G[g]:
                for k,v in D[s][nm].items():
                    x=fw(s,k,n)
                    if x is None or s not in mean: continue
                    c="cheap" if v>=60 else "dear" if v<40 else "mid"
                    b[c].append(x);ex[c].append(x-mean[s])
                    if c=="cheap": c2="cheap+sustain" if D[s]["ok"].get(k) else "cheap+CUT"; b[c2].append(x);ex[c2].append(x-mean[s])
            for c in ("cheap","cheap+sustain","cheap+CUT","mid","dear"):
                if ex[c]: print(f"  {lab} {'DYT5y' if nm=='now' else 'app5+10'} {c:14} {avg(b[c])} | vs own avg {100*sum(ex[c])/len(ex[c]):+.1f}%/y")
        H=sorted({k for s in G[g] for k in D[s]['now']}); mid=H[len(H)//2] if H else 0
        for part,cond in (("1st half",lambda k:k<mid),("2nd half",lambda k:k>=mid)):
            e={c:[fw(s,k,n)-mean[s] for s in G[g] for k,v in D[s]["now"].items() if cond(k) and fw(s,k,n) is not None and s in mean and (v>=60 if c=="cheap" else v<40)] for c in("cheap","dear")}
            print("   ",lab,part,{c:(f"{100*sum(v)/len(v):+.1f}% n{len(v)}" if v else "-") for c,v in e.items()})
print("\n## payout of holdings")
P={}
for s in G["DIV"]+G["SECTOR"]:
    tot=0;out=[]
    for h in R[s]["holdings"]:
        if h["sym"] not in P:
            i=f.info(h["sym"]); P[h["sym"]]=(i.get("payoutRatio"),i.get("freeCashflow"),i.get("dividendYield"),(i.get("dividendRate") or 0)*(i.get("sharesOutstanding") or 0))
        p=P[h["sym"]]; out.append((h["sym"],p[0] and round(p[0],2),p[1] and p[3] and round(p[3]/p[1],2)))
    print("PAY",s,out)
