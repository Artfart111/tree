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
tap("วิธีคิดคะแนน",0); shot("02_help"); tap("ปิด",0,True)
find("บิตคอยน์ ทอง"); shot("03_scan_lower"); find("เพิ่มหุ้น"); shot("04_scan_end"); top()
tap("XLY"); shot("05_detail"); tap("P/E เทียบอดีต",3); shot("06_hint"); tap("ดูเพิ่มเติม"); shot("07_more"); tap("BKNG"); find("กำไรสุทธิ"); shot("08_stock")
top(); tap("📈",0); waitfor("วิธีใช้กราฟ",60); time.sleep(3); shot("09_chart"); tap("วิธีใช้กราฟ",0); shot("10_charthelp"); tap("ปิด",0,True); tap("กลับ",0); tap("กลับ",0)
tap("TLT"); shot("11_tlt"); tap("กลับ",0) or (top(),tap("กลับ",0)); top()
tap("เดโมเทรด",0); waitfor("ETF",30); 
for _ in range(20):
    if not any("กำลังโหลด" in x for x,_ in nodes()): break
    time.sleep(5)
shot("12_demo"); tap("กติกา"); shot("13_rules"); tap("ปิด",0,True)
b=find("เริ่มเดโม"); shot("14_before"); tap("เริ่มเดโม"); time.sleep(2); find("ลบเดโมนี้"); shot("15_running")
tap("เริ่มใหม่",3); shot("16_ask_restart")
bs=[b for s,b in nodes() if s=="เริ่มใหม่"]; print("restart buttons",bs)
if bs: b=bs[-1]; sh("shell","input","tap",str((b[0]+b[2])//2),str((b[1]+b[3])//2)); time.sleep(3)
tap("ประวัติรอบเก่า",3); shot("17_history")
tap("ลบเดโมนี้",3); shot("18_ask_delete"); tap("ลบ",0,True); time.sleep(2); shot("19_deleted")
print("AFTER",[s for s,_ in nodes() if "เริ่ม" in s or "ประวัติ" in s])
print("CRASH",sh("logcat","-d","-s","AndroidRuntime:E")[-3000:])
sh("shell","am","start","-W","-n",f"{PK}/.MainActivity"); time.sleep(5); shot("20_main")
print("CRASH2",sh("logcat","-d","-s","AndroidRuntime:E")[-1500:])
