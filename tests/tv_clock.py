"""Compare the Hunan Economic TV on-picture clock with timestamped TV frames.
Only the dedicated disposable emulator is permitted. Run while outside Hunan.
"""
import subprocess as sp, time, io, datetime as dt, sys
from pathlib import Path
from PIL import Image
root=Path(__file__).resolve().parents[1]
out=root/'build'/'delay'/sys.argv[1]
out.mkdir(exist_ok=True,parents=True)
def adb(*args):
    return sp.check_output([str(root/'.tools/platform-tools/adb.exe'),'-P','5049','-s','emulator-5578',*args],timeout=25)
def now():
    return dt.datetime.now(dt.timezone(dt.timedelta(hours=8))).strftime('%H:%M:%S.%f')[:-3]
assert adb('shell','getprop','ro.kernel.qemu').strip()==b'1'
def screen(name):
    before=now()
    data=adb('exec-out','screencap','-p')
    after=now()
    img=Image.open(io.BytesIO(data))
    assert img.size==(1280,720)
    filename=out/(name+'.png')
    filename.write_bytes(data)
    record=f'{name}\t{before}\t{after}'
    with (out/'clock.tsv').open('a',encoding='utf8') as f:f.write(record+'\n')
    return img,record
def badge(img):
    def gold(x,y):
        r,g,b=img.getpixel((x,y))[:3]
        return r>247 and 202<g<217 and 88<b<111
    return sum(gold(x,y) for x in (66,128) for y in (608,631,644))>=5
adb('shell','am','start','-S','-W','-n','cn.jiankan.livetv/.TvActivity')
time.sleep(1.4)
if '--resume' not in sys.argv:
    adb('shell','input','keyevent','KEYCODE_DPAD_CENTER','KEYCODE_DPAD_RIGHT','KEYCODE_DPAD_RIGHT','KEYCODE_DPAD_DOWN','KEYCODE_DPAD_DOWN','KEYCODE_DPAD_CENTER')
start=time.monotonic()
while True:
    img,record=screen('first')
    if badge(img):break
    if time.monotonic()-start>48:sys.exit('No badge. Inspect first.png')
    time.sleep(.7)
print('initial',round(time.monotonic()-start,1),record,flush=True)
play=time.monotonic()
for sec in [4,9,14,20,30,45,60,80]:
    time.sleep(max(0,play+sec-time.monotonic()))
    _,record=screen('t'+str(sec))
    print(record,flush=True)
