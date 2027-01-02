import json,collections
d={h['sym']:h for r in json.load(open('funds.json'))['rows'] for h in r['holdings']}
def avg(x): return sum(x)/len(x)
def t(v,k):
    if len(v)<3: return 'NONE'
    n=v[-1];b=v[:-1];th=b[-3:];m=avg(th)
    if n<=0: return 'LOSS'
    if any(x<=0 for x in th): return 'BACK'
    if len(b)>=4 and n>k*avg(b[-4:]): return 'PEAK'
    if n>m*1.05 and n>=b[-1]*.98: return 'UP'
    if n<m*.95 and n<b[-1]: return 'DOWN'
    return 'FLAT'
for k in (1.6,1.8,2.0,2.5):
    c=collections.defaultdict(list)
    for s,h in d.items(): c[t(h['profits'],k)].append(s)
    print('ZZ',k,{a:len(b) for a,b in c.items()}); print('ZZ peak',k,c['PEAK'])
print('ZZ back',c['BACK'],'loss',c['LOSS'],'none',c['NONE']); print('ZZ down',c['DOWN'][:60])
print('ZZ len',collections.Counter(len(h['profits']) for h in d.values()))
for s in ('MSFT','PEP','NVDA','MU','INTC','PFE','XOM','GILD'): print('ZZ v',s,d.get(s,{}).get('profits'),d.get(s,{}).get('quality'))
