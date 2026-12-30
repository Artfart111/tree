import json,re,math,time
def load(p):
    d="".join(s.rstrip("\r") for i,s in re.findall(r'DAT 1wk (\d+) (.*)',open(p).read())); w=json.loads(d)
    if w[-1][0]-w[-2][0]<6.5*86400: a,b=w[-2],w[-1]; w[-2:]=[[a[0],a[1],max(a[2],b[2]),min(a[3],b[3]),b[4]]]
    return w
def zig(w,t):
    """Swing highs and lows of at least t."""
    P=[]; hi=lo=0; d=0
    for i in range(1,len(w)):
        if d>=0 and w[i][2]>=w[hi][2]: hi=i
        if d<=0 and w[i][3]<=w[lo][3]: lo=i
        if d>=0 and w[i][3]<w[hi][2]*(1-t) and i>hi: P.append((hi,w[hi][2],1)); d=-1; lo=i
        elif d<=0 and w[i][2]>w[lo][3]*(1+t/(1-t)) and i>lo: P.append((lo,w[lo][3],-1)); d=1; hi=i
    P.append((hi,w[hi][2],1) if d>0 else (lo,w[lo][3],-1)); return P
near=lambda x,ts:max(math.exp(-((math.log(x/t))/.25)**2) for t in ts) if x>0 else 0
def counts(P,n,span=260):
    """Every count that obeys the three Elliott rules and ends at the latest swing."""
    L=[math.log(p[1]) for p in P]; res=[]; first=max(0,next((k for k,p in enumerate(P) if p[0]>n-9*52),0)); E=len(P)-1
    rng=max(L[k] for k in range(first,E+1))-min(L[k] for k in range(first,E+1))
    def ok(s,x):  # x=positions 0..k, s=+1 up / -1 down
        v=[s*L[i] for i in x]; r=[s*P[i][1] for i in x]; k=len(x)-1
        if k==1: return r[1]>r[0]
        if k==2: return v[0]<v[2]<v[1]
        if k==3: return v[3]>v[1]
        if k==4: return v[1]<v[4]<v[3]
        if k==5:
            a,b,c=v[1]-v[0],v[3]-v[2],v[5]-v[4]; return v[5]>v[3] and not(b<a and b<c)
        if k==6: return v[0]<v[6]<v[5]
        if k==7: return v[6]<v[7]<v[5]
        if k==8: return v[0]<v[8]<v[6]
    nodes=[0]
    def go(s,x):
        nodes[0]+=1
        if nodes[0]>6000: return
        k=len(x)-1
        inside=all(min(L[x[-1]],L[x[-2]])<=L[q]<=max(L[x[-1]],L[x[-2]]) for q in range(x[-1]+1,E+1)) if k>=3 else False
        if inside: res.append((score(s,x),s,list(x)))
        if k==8: return
        for j in range(x[-1]+1,E+1,2):
            seg=L[x[-1]:j+1]; up=L[j]>L[x[-1]]
            if L[j]!=(max(seg) if up else min(seg)) or L[x[-1]]!=(min(seg) if up else max(seg)): continue
            x.append(j)
            if ok(s,x): go(s,x)
            x.pop()
    def score(s,x):
        v=[s*L[i] for i in x]; q=[near((v[1]-v[2])/(v[1]-v[0]),(.5,.618)),near((v[3]-v[2])/(v[1]-v[0]),(1.618,2.618))]
        if len(x)>4: q.append(near((v[3]-v[4])/(v[3]-v[2]),(.382,.236)))
        if len(x)>5: q.append(near((v[5]-v[4])/(v[1]-v[0]),(1,.618,1.618)))
        if len(x)>7: q.append(near((v[7]-v[6])/(v[5]-v[6]),(.5,.618)))
        if len(x)>8: q.append(near((v[7]-v[8])/(v[5]-v[6]),(1,1.618)))
        u=[L[i] for i in x]; return sum(q)/len(q)+(max(u)-min(u))/rng+.5*min(1,(P[x[-1]][0]-P[x[0]][0])/span)-.5*(P[E][0]-P[x[-1]][0])/span
    for i in range(first,E):
        go(-P[i][2],[i])
    return sorted(res,key=lambda z:-z[0])
N="0 1 2 3 4 5 a b c".split()
S={"NVO":"/tmp/nvo.txt","NEE":"/tmp/nee_dat.txt","NVDA":"/tmp/NVDA.txt","XLE":"/tmp/XLE.txt"}
if __name__=="__main__":
    for s,p in S.items():
        W=load(p); print("==",s,W[-1][4])
        for t in (.12,.15,.18,.22,.28):
            for back in (0,13,26):
                w=W[:len(W)-back]; P=zig(w,t); R=counts(P,len(w))
                if not R: print(t,back,"none"); continue
                sc,sg,x=R[0]; lab={}
                for r in R[:200]: 
                    if r[0]>R[0][0]*.85: k=("up" if r[1]>0 else "dn")+N[len(r[2])-1]; lab[k]=lab.get(k,0)+1
                if back==0 or t==.18: print(t,"back",back,"valid",len(R),"best",("UP" if sg>0 else "DOWN"),"now",N[len(x)-1],[(N[i],time.strftime("%y-%m",time.gmtime(w[P[j][0]][0])),round(P[j][1],1)) for i,j in enumerate(x)],"close rivals",lab)
