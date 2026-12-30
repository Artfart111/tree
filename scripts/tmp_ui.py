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

def wait_done():
    t0=time.time(); time.sleep(4)
    while time.time()-t0<400:
        n=[s for s,_ in nodes()]; m=[s for s in n if 'กำลัง' in s]
        if not m: break
        print('ZZ t',round(time.time()-t0),m); time.sleep(5)
    print('ZZ added in',round(time.time()-t0)); t0=time.time(); tap('↻ รีเฟรช',0,False,3)
    while time.time()-t0<400:
        n=[s for s,_ in nodes()]; m=[s for s in n if 'กำลัง' in s]
        if not m: break
        print('ZZ r',round(time.time()-t0),m); time.sleep(5)
    print('ZZ refreshed in',round(time.time()-t0))
sh('shell','settings','put','global','hide_error_dialogs','1')
w=[z for s,z in nodes() if s=='Wait']
if w: sh('shell','input','tap',str((w[0][0]+w[0][2])//2),str((w[0][1]+w[0][3])//2)); time.sleep(3)
for _ in range(12):
    sh('shell','content','call','--uri','content://media','--method','scan_volume','--arg','external_primary'); time.sleep(4)
    q=sh('shell','content','query','--uri','content://media/external/images/media','--projection','_data'); print('ZZ media',q)
    if 'shot.png' in str(q): break
    sh('push','scripts/tmp_shot.png','/sdcard/Pictures/shot.png')
tap('+ จากภาพ',0,False,6); shot('02_picker')
def alln():
    sh('shell','uiautomator','dump','/sdcard/u.xml'); x=sh('exec-out','cat','/sdcard/u.xml')
    return [(n.get('text') or '',n.get('content-desc') or '',[int(v) for v in re.findall(r'\d+',n.get('bounds'))]) for n in ET.fromstring(x).iter('node')]
A=alln(); print('ZZ picker',[(a,b,c) for a,b,c in A if a or b][:20])
p=[c for a,b,c in A if 'hoto taken' in b or 'edia taken' in b]
if p: sh('shell','input','tap',str((p[0][0]+p[0][2])//2),str((p[0][1]+p[0][3])//2)); time.sleep(2)
A=alln(); d=[c for a,b,c in A if a.startswith(('Add','Done','Select'))]; print('ZZ add',[a for a,b,c in A if a][:20])
if d: sh('shell','input','tap',str((d[-1][0]+d[-1][2])//2),str((d[-1][1]+d[-1][3])//2))
time.sleep(5); shot('03_reading'); time.sleep(12)
for _ in range(40):
    if not any('กำลัง' in s for s,_ in nodes()): break
    time.sleep(3)
print('ZZ read',[s for s,_ in nodes()]); shot('04_list')
b=[z for s,z in nodes() if s.startswith('เพิ่ม ')]; 
if b: sh('shell','input','tap',str((b[0][0]+b[0][2])//2),str((b[0][1]+b[0][3])//2)); wait_done()
print('ZZ after',[s for s,_ in nodes()][:40]); shot('05_added'); sh('shell','input','swipe','540','1900','540','900','400'); time.sleep(2); shot('06_added2')
print("CRASH",sh("logcat","-d","-s","AndroidRuntime:E")[-3000:])
