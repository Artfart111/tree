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

sh('shell','settings','put','global','hide_error_dialogs','1')
w=[z for s,z in nodes() if s=='Wait']
if w: sh('shell','input','tap',str((w[0][0]+w[0][2])//2),str((w[0][1]+w[0][3])//2)); time.sleep(3)
def txt(l): print('ZZ',l,[s for s,_ in nodes() if s.startswith(('ตัวกรอง','คะแนน','Stage','เจอ')) or ' (' in s or '▾' in s][:24],flush=True)
tap('ตัวกรอง',0); shot('02_panel')
b=[z for s,z in nodes() if s=='คะแนน'][0]; y=b[3]+70; sh('shell','input','swipe','90',str(y),'725',str(y),'900'); time.sleep(2); txt('range'); shot('03_70')
tap('DCA Zone',0); txt('dca+range'); shot('04_dca70'); sh('shell','input','swipe','540','1900','540','900','400'); time.sleep(1.5); shot('05_scrolled'); top()
tap('DCA Zone',0); tap('1',0,True); txt('st1+range'); shot('06_st1'); tap('อื่นๆ',0,True); txt('others'); shot('07_other'); tap('อื่นๆ',0,True); tap('ไทย',0,True); txt('thai'); shot('08_thai')
tap('ล้างตัวกรอง',0); txt('cleared'); tap('ตัวกรอง',0); shot('09_cleared'); tap('XLK'); find('หุ้นท็อป'); sh('shell','input','swipe','540','1900','540','700','400'); time.sleep(1.5); shot('10_xlk')
print("CRASH",sh("logcat","-d","-s","AndroidRuntime:E")[-3000:])
