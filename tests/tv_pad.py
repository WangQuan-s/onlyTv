"""Remote-only channel checks on LiveTv33. Start with 01 saved.

Run python tests/tv_pad.py NEW_LABEL. Check the recorded labels visually.
Add --numbers-only to run just the retired number and D-pad boundary checks.
"""
import argparse
import re
import shlex
import time

from tv_badge import channel, is_gold
from tv_slow_return import require
from tv_startup import ADB, require_version
from tv_timing import EVENT, PACKAGE, PROP, ROOT, TAG, adb, capture, timed_shell, wait_shown


def run(label, numbers_only=False):
    require(ADB[1:] == ['-P','5049','-s','emulator-5578'], 'Wrong TV')
    require(adb('shell','getprop','ro.kernel.qemu').strip()==b'1', 'Expected emulator')
    require(b'LiveTv33' in adb('emu','avd','name').splitlines(), 'Expected LiveTv33')
    pkg = adb('shell','dumpsys','package',PACKAGE)
    require_version(pkg)
    dest = ROOT/'build/quality'/label
    dest.mkdir(exist_ok=False,parents=True)
    old = adb('shell','getprop',PROP).strip().decode()
    keys = dict(c='DPAD_CENTER',u='DPAD_UP',d='DPAD_DOWN',r='DPAD_RIGHT',l='DPAD_LEFT',b='BACK')

    def log(*items):
        with (dest/'test.log').open('a',encoding='utf-8') as f:
            print(*items,file=f)
        print(*items,flush=True)

    def press(sequence):
        return timed_shell('input keyevent '+' '.join('KEYCODE_'+keys[k] for k in sequence))[0]

    def hold():
        # Android 13 keycombination needs a second key to hold for a specified
        # duration. Shift is an unused modifier and never selects a channel.
        return timed_shell('input keycombination -t 1100 KEYCODE_DPAD_CENTER KEYCODE_SHIFT_LEFT')[0]

    def screen(name,cell=None):
        time.sleep(.32)
        _,raw,image = capture()
        (dest/(name+'.png')).write_bytes(raw)
        if cell is not None:
            focus = [i for i in range(12) if is_gold(image,64+164*(i%3),246+90*(i//3))]
            require(focus==[cell],f'{name}: expected focus {cell}, saw {focus}')
        return image

    def shown(start,target,name):
        when,seen,player = wait_shown(start,target,35)
        image = screen(name)
        require(when is not None,f'{name}: expected {target}, got {seen}')
        expected = f'{target:02}' if target in (1,2) else 'other'
        require(channel(image)==expected,f'{name}: missing or wrong channel badge')
        log(name,target,player,(when-start)/1000,'s')
        return when

    def no_tune(start):
        events = [m[2] for line in adb('logcat','-d','-s',TAG+':D').splitlines()
                  if (m:=EVENT.search(line)) and int(m[1])>=start]
        require(not events,f'Unexpected playback event before confirmation: {events}')

    def check_numbers():
        start = hold()
        press('cdlc')   # 1, then 6
        screen('retired16',9)   # Delete, not Watch
        press('c')
        screen('correct1',9)
        press('uurc')   # from Delete to 5, completing 15
        screen('preview15',11)
        no_tune(start)
        shown(press('c'),15,'watch15')
        shown(press('d'),17,'down17')
        shown(press('u'),15,'up15')
        start = hold()
        press('rdclc')  # 5, then 4
        screen('preview54',11)
        no_tune(start)
        shown(press('c'),54,'watch54')
        shown(press('d'),1,'wrap01')
        log('PASS rejected 16, corrected to 15, Down to 17, Up to 15, 54 wraps to 01')

    try:
        adb('shell','setprop',PROP,'D')
        adb('shell','am','force-stop',PACKAGE)
        shown(timed_shell(f'am start -W -n {PACKAGE}/.TvActivity')[0],1,'cold01')
        if numbers_only:
            check_numbers()
            return
        when = shown(press('d'),2,'down02')
        now,_ = timed_shell('true')
        time.sleep(max(0,3.3-(now-when)/1000))
        compact = screen('compact02')
        require(channel(compact) is None and
                any(is_gold(compact,x,y) for x in range(790,1200,2) for y in range(55,97,2)),
                'Expected only the compact Back cue after 3 seconds')
        # Re-enter the current channel, then cancel a partial number. The
        # existing undo should still be valid without any fresh playback.
        before = timed_shell('input keyevent KEYCODE_0 KEYCODE_2 KEYCODE_3 KEYCODE_BACK')[0]
        no_tune(before)
        shown(press('b'),1,'undo01')
        before = press('crr')
        timed_shell('input keyevent KEYCODE_CHANNEL_UP')
        require(is_gold(screen('ch-plus'),60,289),'CH+ should move from 49 to 50')
        timed_shell('input keyevent KEYCODE_CHANNEL_DOWN')
        require(is_gold(screen('ch-minus'),60,216),'CH- should return to 49')
        timed_shell('input keyevent KEYCODE_PAGE_DOWN')
        require(is_gold(screen('short-page'),60,289),'Page Down stuck on six-row group')
        press('b')
        no_tune(before)
        start = timed_shell('input keyevent KEYCODE_2; sleep 2.4; input keyevent KEYCODE_1')[0]
        shown(start,21,'physical21')
        shown(press('b'),1,'back01')
        log('PASS compact Back, Hunan channel and page keys, slow physical digits')
        # Long press from an open guide must not confirm a highlighted row.
        before = press('cd')
        require(is_gold(screen('short-menu'),60,289),'Short OK menu or Down failed')
        hold()
        empty = screen('pad',0)
        press('rdcc')  # 55
        screen('bad55',9)
        press('c')
        screen('correct5',9)
        press('c')
        erased = screen('cleared',9)
        require(erased.crop((52,110,526,190)).tobytes()==empty.crop((52,110,526,190)).tobytes(),
                'Unexpected digits on opening or deleting')
        press('b')
        screen('cancel')
        no_tune(before)
        log('PASS short OK, menu long OK, invalid number, deletion and cancellation')
        start = hold()
        screen('full-pad',0)
        timed_shell('input keyevent --longpress KEYCODE_DPAD_RIGHT')
        screen('held-right',1)  # auto-repeat must not step past 2
        press('c')
        partial = screen('first2',1)
        time.sleep(32)
        later = screen('after32s',1)
        require(partial.crop((48,108,528,193)).tobytes()==later.crop((48,108,528,193)).tobytes(),
                'Input changed during pause')
        press('lc')   # 21
        screen('watch21',11)
        no_tune(start)
        log('PASS first digit retained for 32 seconds, 21 preview did not tune')
        when = shown(press('c'),21,'hunan21')
        now,_ = timed_shell('true')
        time.sleep(max(0,8.5-(now-when)/1000))
        require(channel(screen('expired')) is None,'Banner did not expire')
        before = press('b')
        screen('return-help')
        press('l')
        require(is_gold(screen('recents'),60,289),'Expected previous channel highlighted')
        no_tune(before)
        shown(press('c'),1,'recent01')
        hold()
        press('rcur')  # 2, Up to 0, Right to Watch
        screen('single2',11)
        shown(press('c'),2,'single02')
        shown(press('u'),1,'up01')
        log('PASS expired banner, previous station, one-digit watch, Up and Down')
        check_numbers()
        before = hold()
        press('dcdlc')   # 4, then 9
        screen('preview49',11)
        time.sleep(2)
        no_tune(before)
        shown(press('c'),49,'movie49')
        shown(press('b'),1,'afterMovie01')
        log('PASS confirmed 49, back to 01')
    finally:
        adb('shell','setprop '+PROP+' '+shlex.quote(old))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    parser.add_argument('--numbers-only', action='store_true')
    args = parser.parse_args()
    if not re.fullmatch('[a-zA-Z0-9_-]+',args.label):
        parser.error('Use a new directory name')
    run(args.label, args.numbers_only)
