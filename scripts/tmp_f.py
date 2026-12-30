import json
A=json.load(open("scripts/tmp_stage.json"));R=json.load(open("funds.json"))["rows"];u={h["sym"]:h for r in R for h in r["holdings"]};u.update({r["sym"]:r for r in R})
print("ZZ names",len(u),"stage differs",[(s,A[s],r.get("stage")) for s,r in u.items() if s in A and A[s]!=r.get("stage")][:20],"none",[s for s,r in u.items() if not r.get("stage")])
