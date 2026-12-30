import math
def runs(z):
    o=[]
    for i,v in enumerate(z):
        if v is None: continue
        if o and o[-1][0]==v:o[-1][2]=i
        else:o.append([v,i,i])
    return o
def ordered(z,w,la,K=6.):
    """Live labels -> trends: keep only rises and falls of at least K usual weekly swings, tops start at the peak, bases at the low."""
    n=len(z);R=runs(z)
    # main trends only: +1 rising (2 and its pauses), -1 falling (4 and its pauses)
    T=[]
    for v,a,b in R:
        d={2:1,4:-1}.get(v)
        if d is None:
            if T:T[-1][2]=b
            else:T.append([1 if v==3 else -1,a,b])
        elif T and T[-1][0]==d:T[-1][2]=b
        else:T.append([d,a,b])
    def turn(k):  # extreme between trend k-1 and k
        a,b=T[k-1][1],T[k][2];up=T[k][0]>0;lo=max(a,T[k-1][1]);r=range(lo,min(T[k][1],b)+1)
        return min(r,key=lambda i:w[i][3]) if up else max(r,key=lambda i:w[i][2])
    while len(T)>2:
        X=[turn(k) for k in range(1,len(T))];best=None
        for k in range(1,len(T)-1):   # a middle trend: from turn k to turn k+1
            i,j=X[k-1],X[k];m=math.log(w[j][2]/w[i][3]) if T[k][0]>0 else math.log(w[i][2]/w[j][3]);r=m/max(la[i],.004)
            if r<K and (best is None or r<best[0]):best=(r,k)
        if not best:break
        k=best[1];T[k-1][2]=T[k+1][2];del T[k:k+2]
    y=[None]*n;first=next(i for i,v in enumerate(z) if v)
    for i in range(first,n):y[i]=2 if T[0][0]>0 else 4
    for k in range(1,len(T)):
        t=turn(k);s=T[k][1];s=max(s,t+2);e=n
        for i in range(t+1,n):y[i]=(1 if T[k][0]>0 else 3) if i<s else (2 if T[k][0]>0 else 4)
    # not yet decided: the live label says the last trend is fading
    if z[-1] in(1,3):
        d=T[-1][0];a=max(T[-1][1],0)
        if (z[-1]==3)==(d>0):
            q=range(a,n);t=max(q,key=lambda i:w[i][2]) if d>0 else min(q,key=lambda i:w[i][3])
            for i in range(t+1,n):y[i]=z[-1]
            if y[-1]!=z[-1]:y[-1]=z[-1]
    return y
