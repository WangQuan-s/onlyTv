"""Check the six basic remote keys. Run only in our disposable 720p TV emulator.
Start on CCTV 1 in the foreground. No digit keys, touch or mouse events are sent.
The captured labels should be checked visually after the test.
"""
from pathlib import Path
import subprocess, time, io
from PIL import Image
root=Path(__file__).resolve().parents[1]
out=root/'build/remote'
out.mkdir(exist_ok=True,parents=True)
def adb(*args):
    return subprocess.check_output([str(root/'.tools/platform-tools/adb.exe'),'-P','5049','-s','emulator-5578',*args],timeout=18)
assert adb('shell','getprop','ro.kernel.qemu').strip()==b'1'
def onscreen():
    return any(b'cn.jiankan.livetv' in line and b'mCurrentFocus' in line for line in adb('shell','dumpsys','window').splitlines())
def remote(*keys):
    adb('shell','input','keyevent',*['KEYCODE_'+k for k in keys])
    time.sleep(.48)
def grab(name):
    buf=adb('exec-out','screencap','-p')
    img=Image.open(io.BytesIO(buf))
    assert img.size==(1280,720)
    (out/(name+'.png')).write_bytes(buf)
    return img
def is_gold(image,x,y):
    r,g,b=image.getpixel((x,y))[:3]
    return r>249 and 202<=g<=218 and 90<=b<=110
assert onscreen()
remote('DPAD_CENTER')
assert is_gold(grab('central'),60,215)
remote('DPAD_RIGHT','DPAD_DOWN','DPAD_DOWN')
assert is_gold(grab('satellite'),60,362)
remote('BACK')
assert not is_gold(grab('closed'),60,362)
remote('DPAD_CENTER','DPAD_RIGHT')
assert is_gold(grab('remembered-cursor'),60,362)
remote('DPAD_LEFT')
assert is_gold(grab('left'),60,215)
remote('DPAD_RIGHT','DPAD_CENTER')
for i in range(18):
    time.sleep(1.75)
    f=grab('selected')
    if is_gold(f,65,630):break
assert is_gold(f,65,630),'No video progress confirmed for the chosen satellite station'
print('Menu, both categories, focus, back, playback OK',flush=True)
remote('DPAD_DOWN')
grab('next')
remote('DPAD_UP')
grab('previous')
remote('BACK')
grab('confirm-exit')
remote('BACK')
time.sleep(1.2)
assert not onscreen(),'App should have exited'
adb('shell','am','start','-W','-n','cn.jiankan.livetv/.TvActivity')
time.sleep(.65)
assert onscreen()
grab('restart')
print('Up and down, exit and restart ran. Check channel names in build/remote images.',flush=True)
