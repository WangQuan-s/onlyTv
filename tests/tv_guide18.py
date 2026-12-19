"""Check an upgrade from 1.7 (CCTV-2 saved) using only a D-pad and Back."""
import re
import shlex
import sys
import time
from tv_badge import channel, is_gold
from tv_timing import PACKAGE, PROP, ROOT, adb, capture, timed_shell, wait_shown


def run(label):
    assert adb('shell','getprop','ro.kernel.qemu').strip() == b'1'
    assert b'LiveTv33' in adb('emu','avd','name').splitlines()
    assert re.search(rb'versionName=1\.7\s',adb('shell','dumpsys','package',PACKAGE))
    dest = ROOT/'build/quality'/label
    dest.mkdir(parents=True,exist_ok=False)
    original = adb('shell','getprop',PROP).strip().decode()
    keys = dict(c='DPAD_CENTER', d='DPAD_DOWN', u='DPAD_UP',
                l='DPAD_LEFT', r='DPAD_RIGHT', b='BACK')

    def press(seq):
        return timed_shell('input keyevent '+' '.join('KEYCODE_'+keys[k] for k in seq))[0]

    def screen(name, focus=None, delay=.4):
        time.sleep(delay)
        _, raw, image = capture()
        (dest/(name+'.png')).write_bytes(raw)
        if focus is not None:
            rows = [i for i in range(6) if is_gold(image,60,216+73*i)]
            assert rows == [focus], (name,rows)
        return image

    def shown(start, target, name):
        stamp, seen, player = wait_shown(start,target,20)
        assert stamp is not None, (name,target,seen)
        picture = screen(name)
        expected = f'{target:02}' if target in (1,2) else 'other'
        assert channel(picture) == expected, name
        print(name, target, player, round((stamp-start)/1000,3), flush=True)

    launch = f'am start -W -n {PACKAGE}/.TvActivity'
    try:
        adb('shell','setprop',PROP,'D')
        result = adb('install','-r',str(ROOT/'onlyTv-1.8.apk'))
        assert b'Success' in result, result
        shown(timed_shell(launch)[0],2,'restored02')
        shown(press('u'),1,'one')
        press('l')
        screen('recent',1)
        shown(press('c'),2,'previous')
        shown(press('u'),1,'before-cancel')
        press('cuuu')
        screen('sixteen',3)
        press('c')
        assert channel(screen('loading16',delay=.8)) is None
        shown(press('b'),1,'cancelled')
        shown(press('ddd'),4,'rapid')
        press('l')
        screen('recent-after-cancel',1)
        shown(press('c'),1,'recent-one')
        press('crr')
        screen('hunan',0)
        press('b')
        assert not is_gold(screen('dismissed'),60,216)
        press('bb')
        time.sleep(1)
        assert not any(PACKAGE.encode() in line for line in
                       adb('shell','dumpsys','window').splitlines() if b'mCurrentFocus=' in line)
        shown(timed_shell(launch)[0],1,'relaunched')
        press('l')
        screen('remembered',1)
        shown(press('c'),4,'restored-history')
        press('l')
        time.sleep(.3)
        shown(press('c'),1,'final')
        assert channel(screen('badge-hidden',delay=3.1)) is None
        print('Upgrade, recent stations, cancel, rapid tuning, Hunan and exit passed')
    finally:
        adb('shell','setprop '+PROP+' '+shlex.quote(original))


if __name__ == '__main__':
    if len(sys.argv)!=2 or not re.fullmatch('[a-zA-Z0-9_-]+',sys.argv[1]):
        raise SystemExit('Use tv_guide18.py NEW_LABEL')
    run(sys.argv[1])
