"""Check automatic CCTV-1 selection and normal D-pad behaviour in the disposable TV."""
from pathlib import Path
from tv_startup import RELEASE
import io, subprocess, time, sys
from PIL import Image
from tv_badge import channel, is_gold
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
    if name=='left':
        assert is_gold(pic,60,215) or is_gold(pic,60,289), 'Expected recent stations'
    if name in ('right','hunan'):
        assert is_gold(pic,60,215), 'Expected channel menu on '+name
    return channel(pic)
def wait(name):
    begin=time.perf_counter()
    while True:
        if shot(name) == ('02' if name=='two' else '01'):
            print(name,'badge',round(time.perf_counter()-begin,1),flush=True)
            return
        if time.perf_counter()-begin>88:raise RuntimeError('Inspect '+name)
        time.sleep(.7)
def install(apk):
    res=adb('install','-r',str(apk))
    assert b'Success' in res,res
    print('Installed',apk.name,flush=True)
if '--upgrade' in sys.argv:
    install(root/sys.argv[sys.argv.index('--upgrade')+1])
    start()
    wait('before')
install(root/f'onlyTv-{RELEASE}.apk')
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
press('DPAD_RIGHT','DPAD_RIGHT','DPAD_RIGHT')
shot('hunan')
press('BACK')
press('DPAD_DOWN')
wait('two')
press('DPAD_UP')
wait('one')
time.sleep(18)
shot('after')
print('Completed remote tests',flush=True)
