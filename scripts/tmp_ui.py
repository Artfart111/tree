import subprocess as sp, time, re, base64, sys
import xml.etree.ElementTree as ET
PK="app.portfoliotree"
def sh(*a,b=False):
    r=sp.run(["adb",*a],capture_output=True); return r.stdout if b else r.stdout.decode(errors="replace")
def shot(n):
    d=sh("exec-out","screencap","-p",b=True); open(n+".png","wb").write(d)
    sp.run(["convert",n+".png","-resize","540x","-colors","64","PNG8:"+n+"_s.png"],check=True)
    print("IMG",n,base64.b64encode(open(n+"_s.png","rb").read()).decode(),"END",flush=True)
def nodes():
    for _ in range(4):
        sh("shell","uiautomator","dump","/sdcard/u.xml"); x=sh("exec-out","cat","/sdcard/u.xml")
        try: return [(n.get("text"),[int(v) for v in re.findall(r"\d+",n.get("bounds"))]) for n in ET.fromstring(x).iter("node") if n.get("text")]
        except Exception: time.sleep(2)
    return []
def find(t,scroll=12,exact=False):
    for i in range(scroll+1):
        for s,b in nodes():
            if (s==t if exact else t in s) and b[3]-b[1]>8 and b[3]<2280 and b[1]>90: return b
        if i<scroll: sh("shell","input","swipe","540","1700","540","900","400"); time.sleep(1.2)
def tap(t,scroll=12,exact=False,wait=2.5):
    b=find(t,scroll,exact)
    print("TAP",t,b,flush=True)
    if not b: return False
    sh("shell","input","tap",str((b[0]+b[2])//2),str((b[1]+b[3])//2)); time.sleep(wait); return True
def waitfor(t,s):
    for _ in range(s//4):
        if any(t in x for x,_ in nodes()): return True
        time.sleep(4)
    print("TIMEOUT",t); return False
def top(): 
    for _ in range(9): sh("shell","input","swipe","540","700","540","2000","200")
    time.sleep(1.5)
sh("shell","cmd","uimode","night","no"); sh("logcat","-c")
sh("shell","am","start","-W","-n",f"{PK}/.FundsActivity"); waitfor("สินค้าฟุ่มเฟือย",120); time.sleep(3); shot("01_scan")

def chart(sym):
    b=find(sym,14); 
    for _ in range(3):
        if b and b[3]<1900: break
        sh('shell','input','swipe','540','1500','540','1000','400'); time.sleep(1.2); b=find(sym,0)
    y=(b[1]+b[3])//2; ic=[q for s,q in nodes() if '📈' in s and abs((q[1]+q[3])//2-y)<170]; print('TAP chart',sym,b,ic,flush=True)
    q=ic[0]; sh('shell','input','tap',str((q[0]+q[2])//2),str((q[1]+q[3])//2)); waitfor('EMA200 สัปดาห์',60); time.sleep(2)
tap('XLY'); find('MCD'); sh('shell','input','swipe','540','1500','540','1100','400'); time.sleep(1.5); shot('02_xly_list'); top(); tap('กลับ',0)
tap('XLU'); chart('NEE'); tap('5 ปี',0); shot('03_nee_day5'); tap('Week',0); tap('5 ปี',0); shot('04_nee_week5'); tap('Max',0); shot('05_nee_week_max'); tap('Day',0); tap('1 ปี',0); shot('06_nee_day1'); tap('Month',0); shot('07_month'); tap('กลับ',0); top(); tap('กลับ',0)
tap('XLY'); chart('MCD'); tap('5 ปี',0); shot('08_mcd'); tap('กลับ',0); top(); tap('กลับ',0)
tap('BTC-USD'); shot('09_btc'); b=[q for s,q in nodes() if '📈' in s][0]; sh('shell','input','tap',str((b[0]+b[2])//2),str((b[1]+b[3])//2)); waitfor('EMA200 สัปดาห์',60); time.sleep(2); tap('Max',0); shot('10_btc_chart'); tap('กลับ',0); top(); tap('กลับ',0)
tap('VEA'); find('EWA'); shot('11_vea')
print("CRASH",sh("logcat","-d","-s","AndroidRuntime:E")[-3000:])
