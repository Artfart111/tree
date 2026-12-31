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


w=[z for s,z in nodes() if s=='Wait']
if w: sh('shell','input','tap',str((w[0][0]+w[0][2])//2),str((w[0][1]+w[0][3])//2)); time.sleep(3)
for h in ('อันดับทุกอุตสาหกรรม','บิตคอยน์ ทองคำ','ปันผล & Income'): print('ZZ fold',h,tap(h))
b=find('ETF ทั้งตลาด US'); print('ZZ sec',b); shot('02_sec'); print('ZZ',[s for s,_ in nodes()])
for _ in range(3): sh('shell','input','swipe','540','1900','540','700','400'); time.sleep(1)
shot('03_rows'); print('ZZrows',[s for s,_ in nodes()][-30:])
tap('DCA Zone',0,True) ; print('ZZd',[s for s,_ in nodes()][-22:]); shot('04_dca')
tap('Stage 1',0,True); print('ZZplus',tap('+',0,True,25)); print('ZZadd',[s for s,_ in nodes()][-30:]); shot('05_added')
print('ZZchart',tap('📈',0,True,10)); print('ZZc',[s for s,_ in nodes()][:12]); shot('06_chart')
print("CRASH",sh("logcat","-d","-s","AndroidRuntime:E")[-3000:])
