import json, urllib.request, fund_scan as f
R=json.load(open("funds.json"))["rows"]; u={h["sym"]:h for r in R for h in r["holdings"]}
O={r["sym"]:r for r in json.loads(urllib.request.urlopen("https://raw.githubusercontent.com/Artfart111/tree/fund-data/funds.json").read())["rows"]}
p=lambda x:None if x is None else round(100*x,2)
print("YLD funds",[(r["sym"],p(r["yld"]),"yahoo",p(O[r["sym"]]["yld"]) if r["sym"] in O else None,"dyld",p(r.get("dyld"))) for r in R])
print("MOVE",[(r["sym"],round(O[r["sym"]]["score"] or 0),round(r["score"] or 0)) for r in R if r["sym"] in O and abs((O[r["sym"]]["score"] or 0)-(r["score"] or 0))>=3])
print("YLD none",[s for s,h in u.items() if h["yld"] is None],"zero",[s for s,h in u.items() if h["yld"]==0])
bad=[]
for s,h in u.items():
    i=f.info(s); a=f.num(i.get("dividendYield")); b=f.num(i.get("trailingAnnualDividendYield")); y=p(h["yld"]) or 0
    if abs(y-(a or 0))>max(.4,.25*(a or 0)): bad.append((s,y,"fwd",a,"trail",p(b)))
print("YLD differs",len(bad),"/",len(u))
for i in range(0,len(bad),12): print("YLD d",bad[i:i+12])
z=[(h["sym"],round(h["score"] or 0),p(h["yld"])) for h in u.values() if h["dca"]]; print("ZONE",[r["sym"] for r in R if r["dca"]],len(z),sorted(z,key=lambda q:-q[1]))
