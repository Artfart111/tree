import json,urllib.request
o={r["sym"]:r for r in json.loads(urllib.request.urlopen("https://raw.githubusercontent.com/Artfart111/tree/fund-data/funds.json").read())["rows"]}
n={r["sym"]:r for r in json.load(open("funds.json"))["rows"]}
g=lambda x:None if x is None else round(x)
for s,r in n.items(): 
    p=o.get(s,{}); print("CMP",s,"n",len(p.get("holdings",[])),len(r["holdings"]),"val",g(p.get("val")),g(r["val"]),"fund",g(p.get("fund")),g(r["fund"]),"score",g(p.get("score")),g(r["score"]))
a={h["sym"]:h for r in o.values() for h in r["holdings"]}; b={}
for r in n.values():
    for h in r["holdings"]:
        if h["sym"] in b and g(b[h["sym"]]["score"])!=g(h["score"]): print("DUPDIFF",h["sym"])
        b[h["sym"]]=h
print("UNIQ",len(a),len(b))
print("NEW",[(s,g(h["score"]),g(h["fund"]),"loss" if h["loss"] else "" if h["val"] is not None else "nodata") for s,h in b.items() if s not in a])
print("GONE",[s for s in a if s not in b])
print("MOVED",[(s,g(a[s]["score"]),g(h["score"])) for s,h in b.items() if s in a and abs((a[s]["score"] or 0)-(h["score"] or 0))>=4])
