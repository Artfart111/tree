import json
R=json.load(open("funds.json"))["rows"]; u={h["sym"]:h for r in R for h in r["holdings"]}
g=lambda x:x if x is None else round(100*x,1)
print("ZONE funds",[(r["sym"],g(r["emaDistW"])) for r in R if r["dca"]]); z=[(s,g(h["emaDistW"]),h["score"] and round(h["score"]),round(h["fund"] or 0)) for s,h in u.items() if h["dca"]]
print("ZONE stocks",len(z),"/",len(u),z); print("ZONE near but not",[(s,g(h["emaDistW"])) for s,h in u.items() if not h["dca"] and h["emaDistW"] is not None and abs(h["emaDistW"])<.02])
