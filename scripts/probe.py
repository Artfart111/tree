import time,fund_scan as f
for s in "NVO MDLZ SCHD ASML TSM SAP TM SHEL BABA NVS".split():
    c=f.closes(s); i=f.info(s); p=f._PAID.get(s,[]); print("Y",s,c[-1],"paid",[(time.strftime("%y-%m-%d",time.gmtime(t)),round(v,3)) for t,v in p][-5:],"yield",round(100*f.paid_yield(p,c[-1],time.time()),2),"once",f.one_off(p,time.time()),"yahoo fwd%",i.get("dividendYield"),"trail",i.get("trailingAnnualDividendYield"),"rate",i.get("trailingAnnualDividendRate"),i.get("financialCurrency"))
