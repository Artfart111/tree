import yfinance as yf, fund_scan as f
o=[]
for x in "DELTA ADVANC GULF AOT PTT CPALL PTTEP KBANK TRUE SCB SCC BDMS KTB BBL CPN GPSC TTB MINT CPF BH CRC PTTGC TOP IVL BEM HMPRO CPAXT OR TISCO KTC KKP WHA TU LH EGCO RATCH BGRIM TLI SCGP BTS CCET HANA COM7 CBG OSP MTC SAWAD BCP AWC TIDLOR JMT VGI BANPU IRPC".split():
    i=f.info(x+".BK"); o.append((i.get("marketCap") or 0,x))
for n,(c,x) in enumerate(sorted(o,reverse=True)[:22],1): print("CAP",n,x,round(c/1e9))
for s in [a for a,_,_ in f.SECTORS]+["QQQ"]:
    import yfinance
    y=[f.fix_symbol(str(q)) for q in yfinance.Ticker(s).funds_data.top_holdings.index]; g=f.company_holdings(s,y); print("LIST",s,g and [(a,round(100*w,1)) for a,_,w in g])
