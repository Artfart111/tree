import math, warnings
import yfinance as yf
warnings.filterwarnings("ignore")
def h(s,adj): 
    x=yf.Ticker(s).history(period="max",interval="1mo",auto_adjust=adj)["Close"].dropna(); return {(t.year*12+t.month-1):float(v) for t,v in x.items()}
def rep(n,q):
    if len(q)<6: print(f"   {n:34} n={len(q)} too few"); return
    print(f"   {n:34} n={len(q)} avg {100*sum(q)/len(q):+.1f}%/y  lost money {100*sum(r<0 for r in q)/len(q):.0f}%")
for ys,etf in (("^TYX","TLT"),("^FVX","BND")):
    Y={k:(v/10 if v>20 else v) for k,v in h(ys,False).items()}; T=h(etf,True); P=h(etf,False); last=max(Y)
    print("##",etf,"yield now",round(Y[last],2),"1y ago",round(Y[last-12],2),"| price",round(P[last],2),"1y ago",round(P[last-12],2),"10-month avg",round(sum(P[last-i] for i in range(10))/10,2))
    print("   price by Dec:",{(k//12):round(P[k]) for k in sorted(P) if k%12==11 and k//12>=2018})
    print("   yield by Dec:",{(k//12):round(Y[k],2) for k in sorted(Y) if k%12==11 and k//12>=2018})
    S=[]
    for k in sorted(T):
        w=[Y[i] for i in range(k-119,k+1) if i in Y]
        if len(w)<110 or k-12 not in Y: continue
        m=sum(w)/len(w); sd=max(math.sqrt(sum((x-m)**2 for x in w)/len(w)),.3); s=max(0,min(1,.5+(Y[k]-m)/sd/4))*100
        pw=[P[i] for i in range(k-9,k+1) if i in P]
        S.append((k,s,Y[k]-Y[k-12],len(pw)==10 and P[k]>sum(pw)/10))
    for y in (1,3):
        f=lambda k:(T[k+12*y]/T[k])**(1/y)-1; ok=[x for x in S if x[0]+12*y in T]
        print(f"  hold {y}y, all months:"); rep("any month",[f(k) for k,*_ in ok])
        rep("10y window says cheap",[f(k) for k,s,d,u in ok if s>=60])
        rep("YoY: yield up on last year = cheap",[f(k) for k,s,d,u in ok if d>=.25])
        rep("YoY: yield down on last year = dear",[f(k) for k,s,d,u in ok if d<=-.25])
        rep("cheap + price above 10m avg",[f(k) for k,s,d,u in ok if s>=60 and u])
        rep("cheap + price below 10m avg",[f(k) for k,s,d,u in ok if s>=60 and not u])
