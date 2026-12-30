import yfinance as yf,json
for iv,per in (("1wk","max"),("1d","6y")):
    x=yf.Ticker("NVO").history(start="2005-01-01" if iv=="1wk" else "2020-10-01",interval=iv,auto_adjust=False).dropna(subset=["Close"])
    s=json.dumps([[int(t.timestamp()),round(o,2),round(h,2),round(l,2),round(c,2)] for t,o,h,l,c in zip(x.index,x.Open,x.High,x.Low,x.Close)],separators=(",",":"))
    for i in range(0,len(s),4000): print("DAT",iv,i,s[i:i+4000])
