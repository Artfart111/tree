import fund_scan as f, valuation as va
m=f.load_macro(); print("errors",m["err"])
for sym,key,mat in (("TLT","y30",30),("BND","y5",5)):
    a,b=[{round(t/86400):v for t,v in m[k][key]} for k in ("over_inflation","over_bills")]
    ys=m[key]; ts=[round(t/86400) for t,_ in ys]; y=[v for _,v in ys]
    T=[1.0]
    for i in range(1,len(y)):
        c,z,N=y[i-1]/100,y[i]/100,mat-1/12; T.append(T[-1]*(c/12+c*(1-(1+z/2)**(-2*N))/z+(1+z/2)**(-2*N)))
    for win in (120,180,240,300,9999):
        def S(i,parts=False):
            o=[]
            for s in (a,b):
                p=[s[t] for t in ts[max(0,i-win+1):i+1] if t in s]
                o.append(100*sum(x<s[ts[i]] for x in p)/len(p) if ts[i] in s and len(p)>=100 else None)
            return o if parts else va.blend([{"score":o[0],"weight":.55},{"score":o[1],"weight":.30}])
        sc=[S(i) if i>=120 else None for i in range(len(y))]
        print(f"== {sym} window {win//12 if win<9999 else 'all'}y now {sc[-1]:.0f} parts {[round(x) for x in S(len(y)-1,True)]}")
        for h in (12,36):
            q=[(sc[i],(T[i+h]/T[i])**(12/h)-1,i) for i in range(240,len(y)-h) if sc[i] is not None]
            out=[]
            for n,lo,hi in (("cheap",60,101),("fair",40,60),("dear",-1,40)):
                v=[r for s,r,_ in q if lo<=s<hi]; out.append(f"{n} {100*len(v)/len(q):.0f}% of months {100*sum(v)/len(v):+.1f}%/y loss {100*sum(x<0 for x in v)/len(v):.0f}%" if v else n+" none")
            def corr(z):
                n=len(z);x=[p[0] for p in z];w=[p[1] for p in z];mx,mw=sum(x)/n,sum(w)/n
                return sum((p-mx)*(r-mw) for p,r in zip(x,w))/(sum((p-mx)**2 for p in x)*sum((r-mw)**2 for r in w))**.5
            k=len(q)//2; print(f"   {h}m "+" | ".join(out)+f" | corr {corr(q):+.2f} halves {corr(q[:k]):+.2f} {corr(q[k:]):+.2f}")
