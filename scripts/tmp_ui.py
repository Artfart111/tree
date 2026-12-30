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

def sw(n=1):
    for _ in range(n): sh('shell','input','swipe','540','1900','540','700','400'); time.sleep(1)
shot('01b_top'); sw(); shot('02_zone'); b=[q for s,q in nodes() if '▾' in s and len(s)<14]; print('ZCARD',b[:2]); sh('shell','input','tap',str(b[0][0]+20),str((b[0][1]+b[0][3])//2)); time.sleep(1.5); shot('03_open'); top()
tap('อยู่ใน DCA Zone'); shot('04_folded'); tap('XLP'); find('หุ้นท็อป'); sw(); shot('05_xlp'); top(); tap('กลับ',0)
find('บิตคอยน์ ทองคำ'); sw(); shot('06_other'); find('ปันผล & Income'); sw(); shot('07_div'); top(); tap('VEA'); shot('08_vea')
print("CRASH",sh("logcat","-d","-s","AndroidRuntime:E")[-3000:])
