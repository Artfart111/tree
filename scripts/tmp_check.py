
import fund_scan as f, valuation as va, time
for s in ("M&M.NS","BS6.SI","PDD","BP.L"):
    i=f.info(s); w=f.history(s,"10y","1wk"); e=f.reported_eps(s); n=va.reports_per_year(e)
    print("CHK",s,i.get("currency"),i.get("financialCurrency"),"tpe",i.get("trailingPE"),"fpe",i.get("forwardPE"),"px",w[-1][1],"n",n,"ttm",va.eps_at(e,w[-1][0],n),"eps",[round(v,2) for _,v in e][-24:])
    k=f.fetch_stock(s); print("CHK",s,va.latest_pe(k),va.stock_valuation(k,None,time.time()),k["quality"])
r=f.etf("INDA","","",parent="VWO"); print("CHK INDA",r["val"],[(p["value"],p["score"]) for p in r["valParts"]])
