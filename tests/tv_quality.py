"""Check automatic CCTV-1 selection and normal D-pad behaviour in the disposable TV."""
from pathlib import Path
import io, subprocess, time, sys
from PIL import Image
root=Path(__file__).resolve().parents[1]
out=root/'build'/'quality'/sys.argv[1]
out.mkdir(exist_ok=True,parents=True)
def adb(*args):
    return subprocess.check_output([str(root/'.tools/platform-tools/adb.exe'),'-P','5049','-s','emulator-5578',*args],timeout=50)
assert adb('shell','getprop','ro.kernel.qemu').strip()==b'1'
def start():
    adb('shell','am','start','-S','-W','-n','cn.jiankan.livetv/.TvActivity')
def press(*keys):
    adb('shell','input','keyevent',*['KEYCODE_'+key for key in keys])
    time.sleep(.7)
def shot(name):
    raw=adb('exec-out','screencap','-p')
    (out/(name+'.png')).write_bytes(raw)
    pic=Image.open(io.BytesIO(raw))
    assert pic.size==(1280,720)
    def gold(x,y):
        r,g,b=pic.getpixel((x,y))[:3]
        return r>247 and 202<g<217 and 88<b<111
    if name in ('left','right','hunan'):
        assert gold(60,215), 'Expected channel menu on '+name
    return sum(gold(x,y) for x in (66,128) for y in (608,631,644))>=5
def wait(name):
    begin=time.perf_counter()
    while True:
        if shot(name):
            print(name,'badge',round(time.perf_counter()-begin,1),flush=True)
            return
        if time.perf_counter()-begin>88:raise RuntimeError('Inspect '+name)
        time.sleep(.7)
def install(version):
    apk=root/('JianKanTV-'+version+'.apk')
    if version=='1.5' and not apk.exists():
        apk=root/'JianKanTV.apk'
    res=adb('install','-r',str(apk))
    assert b'Success' in res,res
    print('Installed',apk.name,flush=True)
if '--upgrade' in sys.argv:
    install('1.4')
    start()
    wait('before')
install('1.5')
start()
time.sleep(1)
shot('loading')
wait('default')
time.sleep(12)
shot('play')
press('DPAD_RIGHT')
shot('right')
press('BACK')
press('DPAD_LEFT')
shot('left')
press('DPAD_RIGHT','DPAD_RIGHT')
shot('hunan')
press('BACK')
press('DPAD_DOWN')
wait('two')
press('DPAD_UP')
wait('one')
time.sleep(18)
shot('after')
print('Completed remote tests',flush=True)
