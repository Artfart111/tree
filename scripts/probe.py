import json,random,statistics as st,yfinance as yf
S=json.load(open("scripts/syms.json")); names=S["stocks"]+S["funds"]
def zig(H,L,t):
    P=[];hi=lo=0;d=0
    for i in range(1,len(H)):
        if d>=0 and H[i]>=H[hi]:hi=i
        if d<=0 and L[i]<=L[lo]:lo=i
        if d>=0 and L[i]<H[hi]*(1-t) and i>hi:P.append((hi,H[hi],1));d=-1;lo=i
        elif d<=0 and H[i]>L[lo]*(1+t/(1-t)) and i>lo:P.append((lo,L[lo],-1));d=1;hi=i
    return P
R={.08:[],.12:[],.18:[]}
for i in range(0,len(names),40):
    d=yf.download(names[i:i+40],period="max",interval="1wk",auto_adjust=False,group_by="ticker",progress=False)
    for s in names[i:i+40]:
        try:x=d[s].dropna(subset=["Close"]);x=x[x.index>="1995"]
        except Exception:continue
        H=[float(v) for v in x["High"]];L=[float(v) for v in x["Low"]]
        if len(H)<200:continue
        for t in R:
            P=zig(H,L,t)
            for a,b,c in zip(P,P[1:],P[2:]):
                if a[2]==-1 and b[1]>a[1]*1.3: r=(b[1]-c[1])/(b[1]-a[1]); R[t].append(r)
for t,v in R.items():
    n=len(v); near=lambda c,h=.02:sum(abs(x-c)<=h for x in v)
    print("FB",t,"pullbacks",n,"range .2-.9",sum(.2<=x<=.9 for x in v))
    for f in (.236,.382,.5,.618,.786):
        exp=(near(f-.06)+near(f+.06)+near(f-.05)+near(f+.05))/4
        print("FB",t,f"level {f}: within 2 points {near(f)} ({100*near(f)/n:.1f}%) neighbours {exp:.0f} ({100*exp/n:.1f}%) ratio {near(f)/max(exp,1):.2f}")
    fib=sum(near(f) for f in (.382,.5,.618)); rnd=sum(near(f) for f in (.33,.44,.56)); rn2=sum(near(f) for f in (.44,.56,.68)); print("FB",t,"38/50/62",fib,"shifted 33/44/56",rnd,"44/56/68",rn2)
