import time, yfinance as yf, fund_scan as f, valuation as va
tnx=f.load_macro()["y10"]; now=time.time()
for s in ("QQQ","XLC","SET50"):
    if s=="SET50": hs=[f.stock(x,x,0.0) for x in f.SET50_STOCKS]; px="^SET50.BK"
    else:
        y=[f.fix_symbol(str(q)) for q in yf.Ticker(s).funds_data.top_holdings.index]; print("Q",s,"yahoo",y)
        hs=[f.stock(*x) for x in f.company_holdings(s,y)]; px=s
    w=f.history(px,"10y","1wk") or f.history("^SET.BK","10y","1wk")
    for h in hs: h["loss"]=va.losing_money(h,va.stock_valuation(h,None,now))
    m=va.METHOD.get(s) or (va.INTL if s=="SET50" else va.FORWARD)
    for k in range(8,16):
        v,p,wr=va.fund_valuation(m,hs[:k],w,[],tnx,now); print("Q",s,k,hs[k-1]["sym"],round(100*hs[k-1]["weight"],1),"eps quarters",len(hs[k-1].get("ey") or []),"val",v and round(v,1),[(q.get("label") or q.get("name"),q.get("score") and round(q["score"])) if isinstance(q,dict) else q for q in p])
