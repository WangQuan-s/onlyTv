"""Smoke test by pressing number keys in a dedicated 1280x720 Android TV test emulator.
Requires Pillow, .tools/platform-tools and the app already in foreground. No access to physical devices.
The gold channel badge appears only after the video clock has advanced."""
from pathlib import Path
import csv, io, sys, subprocess as sp, time, hashlib, os
from PIL import Image

root = Path(__file__).resolve().parents[1]
adb = [str(root/'.tools/platform-tools/adb.exe'),'-P','5049','-s','emulator-5578']
assert sp.check_output(adb+['shell','getprop','ro.kernel.qemu']).strip()==b'1'
assert 'cn.jiankan.livetv' in sp.check_output(adb+['shell','dumpsys','window','windows']).decode(errors='ignore')
out = root/'build'/'smoke'/hashlib.sha256((root/'onlyTv-1.5.1.apk').read_bytes()).hexdigest()[:10]
out.mkdir(parents=True,exist_ok=True)
rows=[r for r in csv.reader((root/'app/assets/channels.tsv').open(encoding='utf-8'),delimiter='\t') if r and r[0] not in ('[satellite]','[hunan]')]
def screenshot():
    data=sp.check_output(adb+['exec-out','screencap','-p'],timeout=15)
    img=Image.open(io.BytesIO(data))
    assert img.size==(1280,720)
    return data,img
def gold(image,xy):
    r,g,b=image.getpixel(xy)[:3]
    return r>248 and 203<=g<=216 and 91<=b<=110
def test(no):
    start=time.monotonic()
    sp.run(adb+['shell','input','keyevent',*[str(7+int(k)) for k in f'{no:02}']],check=True)
    time.sleep(3.0)
    status='check'
    while True:
        data,img=screenshot()
        passed=sum(gold(img,(x,y)) for x in (66,128) for y in (608,631,644))>=5
        delay=time.monotonic()-start
        if passed:
            status='badge'
            break
        if delay>43*len(rows[no-1][2:])+1:break
        time.sleep(1)
    (out/f'{no:02}.png').write_bytes(data)
    record=f'{no:02}\t{rows[no-1][0]}\t{status}\t{delay:.1f}'
    print(record,flush=True)
    with (out/'results.tsv').open('a',encoding='utf-8') as log:log.write(record+'\n')
for n in map(int,sys.argv[1:]) if len(sys.argv)>1 else range(1,len(rows)+1):
    test(n)
