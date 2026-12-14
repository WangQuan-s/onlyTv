"""Measure both APKs in an isolated 720p Android TV emulator. Use only the D-pad.
First run on CCTV-1 with a fresh activity. Last step returns to CCTV-1.
The first screenshot with the station badge is an upper bound, including capture time.
"""
import io, subprocess, sys, time
from pathlib import Path
from PIL import Image
root = Path(__file__).resolve().parents[1]
dest = root/'build'/'v11'/sys.argv[1]
dest.mkdir(exist_ok=True,parents=True)
def adb(*args):
    return subprocess.check_output([str(root/'.tools/platform-tools/adb.exe'),'-P','5049','-s','emulator-5578',*args],timeout=25)
assert adb('shell','getprop','ro.kernel.qemu').strip()==b'1'
def shot(name):
    b=adb('exec-out','screencap','-p')
    (dest/(name+'.png')).write_bytes(b)
    img=Image.open(io.BytesIO(b))
    assert img.size==(1280,720)
    return img
def keys(sequence):
    adb('shell','input','keyevent',*['KEYCODE_DPAD_'+{'c':'CENTER','d':'DOWN','u':'UP','r':'RIGHT','l':'LEFT'}[k] for k in sequence])
def badge(img):
    def yellow(x,y):
        r,g,b=img.getpixel((x,y))[:3]
        return r>247 and 202<g<217 and 88<b<111
    return sum(yellow(x,y) for x in (66,128) for y in (608,631,644))>=5
def wait_picture(name, start, limit):
    while True:
        img=shot(name)
        elapsed=time.perf_counter()-start
        if badge(img):break
        if elapsed>limit:
            print('Check',name,elapsed,flush=True)
            return False
        time.sleep(.45)
    line=f'{name}\t{elapsed:.2f}'
    print(line,flush=True)
    with (dest/'timings.tsv').open('a',encoding='utf-8') as f:f.write(line+'\n')
    return True
def run():
    adb('shell','am','force-stop','cn.jiankan.livetv')
    start=time.perf_counter()
    adb('shell','am','start','-W','-n','cn.jiankan.livetv/.TvActivity')
    if '--hunan' in sys.argv:
        # Both presses clamp at the right edge, even when resuming on satellite TV.
        # Start outside Hunan so the first saved position in the Hunan tab is 49.
        time.sleep(1.2)
        steps=[('49','crrc'),('50','d'),('51','d'),('52','d'),('53','d'),('54','d'),
               ('return51','uuu')]
    else:
        if not wait_picture('cold01',start,87):sys.exit(2)
        steps=[('02','d'),('21','crddc'),('22','d'),('23','d'),('01','cluc')]
    for label,seq in steps:
        # Navigate the guide first, then time from the actual tune command.
        if seq.startswith('c'):
            keys(seq[:-1])
            time.sleep(.35)
            shot('menu'+label)
            seq=seq[-1]
        start=time.perf_counter()
        keys(seq)
        time.sleep(.60)
        if not wait_picture(label,start,87):sys.exit(3)
if __name__=='__main__':run()
