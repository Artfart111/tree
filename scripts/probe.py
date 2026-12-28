import yfinance as yf,json
for iv,per in (("1wk","max"),("1d","5y")):
    x=yf.Ticker("NEE").history(period=per,interval=iv,auto_adjust=False).dropna(subset=["Close"])
    r=[[int(t.timestamp()),round(o,2),round(h,2),round(l,2),round(c,2),int(v)] for t,o,h,l,c,v in zip(x.index,x.Open,x.High,x.Low,x.Close,x.Volume)]
    if iv=="1wk": r=r[-900:]
    s=json.dumps(r,separators=(",",":"))
    for i in range(0,len(s),4000): print("DAT",iv,i,s[i:i+4000])
