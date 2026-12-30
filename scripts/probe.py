import yfinance as yf
for s in "EWY EWT EWJ EWM EWU INDA XLB XLP COST ADVANC.BK KTB.BK GULF.BK BDMS.BK PTT.BK 1398.HK C6L.SI Z74.SI RELIANCE.NS B3SA3.SA GMEXICOB.MX FEMSAUBD.MX CFR.SW 005930.KS HSBA.L VYLR PCG BBDC4.SA VALE3.SA 1155.KL O".split():
    h=yf.Ticker(s).history(period="3y",auto_adjust=False); d=h["Dividends"]; print("PAY",s,"price",round(float(h["Close"].dropna().iloc[-1]),2),[(str(t.date())[2:],round(float(v),3)) for t,v in d.items() if v>0][-14:],"cg",[(str(t.date())[2:],round(float(v),2)) for t,v in (h["Capital Gains"].items() if "Capital Gains" in h else []) if v>0][-3:])
