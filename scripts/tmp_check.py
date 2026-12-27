import time, fund_scan as f, valuation as va
m=f.load_macro(); print("errors",m["err"],"mvrv",m["mvrv"])
for sym,key,mat in (("TLT","y30",30),("BND","y5",5)):
    parts,val=f.macro_factors(sym,"bond",m); print(sym,"val",val); [print("  ",p) for p in parts]
    a,b=[{round(t/86400):v for t,v in m[k][key]} for k in ("over_inflation","over_bills")]
    ys=m[key]; ts=[round(t/86400) for t,_ in ys]; y=[v for _,v in ys]
    T=[1.0]
    for i in range(1,len(y)):
        c,z,N=y[i-1]/100,y[i]/100,mat-1/12; T.append(T[-1]*(c/12+c*(1-(1+z/2)**(-2*N))/z+(1+z/2)**(-2*N)))
    for h in (12,36):
        g={"cheap":[],"fair":[],"dear":[]}; near=[]
        for i in range(120,len(y)-h):
            r=lambda s:(lambda p:100*sum(x<s[ts[i]] for x in p)/len(p))([s[t] for t in ts[:i+1] if t in s]) if ts[i] in s else None
            s=va.blend([{"score":r(a),"weight":.55},{"score":r(b),"weight":.30}])
            if s is None: continue
            q=(T[i+h]/T[i])**(12/h)-1; g["cheap" if s>=60 else "dear" if s<40 else "fair"].append(q)
            if val and abs(s-val)<=7: near.append(q)
        for n,v in list(g.items())+[("like today",near)]:
            if v: print(f"   {sym} hold {h}m {n:10} n={len(v):3} avg {100*sum(v)/len(v):+.1f}%/y loss {100*sum(x<0 for x in v)/len(v):.0f}%")
for sym,k in (("GLD","gold"),("BTC-USD","btc")):
    parts,val=f.macro_factors(sym,k,m); print(sym,"val",val); [print("  ",p) for p in parts]
