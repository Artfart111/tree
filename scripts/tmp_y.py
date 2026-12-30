import json,time,urllib.request,fund_scan as f
R=json.loads(urllib.request.urlopen("https://raw.githubusercontent.com/Artfart111/tree/fund-data/funds.json").read())["rows"]
S=sorted({h["sym"] for r in R for h in r["holdings"]}|{r["sym"] for r in R if r["sym"]!="SET50"}); o={}
for s in S:
    c=f.closes(s); p=f._PAID.get(s,[]); o[s]=(round(100*(f.paid_yield(p,c[-1] if c else None,time.time()) or 0),2),f.one_off(p,time.time()))
print("Y once",[(s,v[0]) for s,v in o.items() if v[1]]); print("Y high",[(s,v[0]) for s,v in o.items() if v[0]>6 and not v[1]]); print("Y chk",{s:o[s] for s in "VALE3.SA 1398.HK COST EWY EWJ XLP KTB.BK HSBA.L O MCD NVDA".split()})
