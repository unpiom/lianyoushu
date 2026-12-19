"""Run on one unlocked Android device with the target version already installed."""
import os,subprocess,sys,re,time,xml.etree.ElementTree as ET
adb = os.environ.get("ADB", "adb")
if len(sys.argv)!=2 or not re.fullmatch(r'\d+\.\d+\.\d+',sys.argv[1]):
 raise SystemExit('usage: python tools/device_smoke.py VERSION')
pkg='com.lianji.fitlog'
def shell(*args):
 return subprocess.check_output([adb,'shell',*args],timeout=20).decode('utf8','replace')
def nodes():
 raw=shell('uiautomator','dump','/dev/tty')
 if '<hierarchy' not in raw:
  raise RuntimeError('UI not accessible')
 xml=ET.fromstring(raw[raw.index('<hierarchy'):raw.index('</hierarchy>')+12])
 els=[n.attrib for n in xml.iter('node') if n.get('package')==pkg]
 if not els: raise RuntimeError('app not visible')
 return els
def click(els,key,label):
 hits=[n for n in els if n[key]==label and n['clickable']=='true' and n['enabled']=='true']
 if len(hits)!=1: raise RuntimeError('Expected one control: '+label)
 a,b,c,d=map(int,re.findall(r'\d+',hits[0]['bounds']))
 if not re.search(r'mCurrentFocus=.*com\.lianji\.fitlog/',shell('dumpsys','window','windows')):raise RuntimeError('activity not focused')
 shell('input','tap',str((a+c)//2),str((b+d)//2))
 time.sleep(.55)
 return nodes()
if 'versionName='+sys.argv[1] not in shell('dumpsys','package',pkg):
 raise RuntimeError('Wrong app version')
print(shell('am' ,'start','-W','-n',pkg+'/.MainActivity'))
time.sleep(1)
els=nodes()
if any(n['text']=='更新公告' for n in els):
 if not any(('v'+sys.argv[1]) in n['text'] for n in els):
  raise RuntimeError('Expected current announcement')
 print('announcement present')
 els=click(els,'text','知道了')
def check(label):
 if not any(n['text']==label for n in els):raise RuntimeError('Missing '+label)
 print('OK',label)
check('今日体重')
for tab,label in [('体重','近 30 天体重'),('训练','今日训练'),('复盘','本周复盘'),('今天','今日体重')]:
 els=click(els,'content-desc',tab)
 check(label)
