"""Run python tests/tv_glide.py NEW_LABEL on LiveTv33 with 01 saved.

Inspect held02.png for the channel preview over the original programme.
"""
import re
import shlex
import sys
import time
from concurrent.futures import ThreadPoolExecutor

from tv_badge import channel
from tv_slow_return import require
from tv_startup import ADB, require_version
from tv_timing import EVENT, PACKAGE, PROP, ROOT, TAG, adb, capture, timed_shell, wait_shown


def run(label):
    require(ADB[1:] == ['-P', '5049', '-s', 'emulator-5578'], 'Wrong TV')
    require(adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1', 'Expected emulator')
    require(b'LiveTv33' in adb('emu', 'avd', 'name').splitlines(), 'Expected LiveTv33')
    pkg = adb('shell', 'dumpsys', 'package', PACKAGE)
    require_version(pkg)
    dest = ROOT / 'build/quality' / label
    dest.mkdir(parents=True, exist_ok=False)
    old = adb('shell', 'getprop', PROP).strip().decode()
    keys = dict(u='DPAD_UP', d='DPAD_DOWN', b='BACK')

    def note(*items):
        print(*items, flush=True)
        with (dest / 'test.log').open('a', encoding='utf-8') as log:
            print(*items, file=log)

    def press(seq):
        return timed_shell('input keyevent ' + ' '.join('KEYCODE_' + keys[k] for k in seq))[0]

    def hold(ms):
        # Android 13 sends a down/up pair without repeats. Shift is unused.
        return timed_shell(f'input keycombination -t {ms} KEYCODE_DPAD_DOWN KEYCODE_SHIFT_LEFT')[0]

    def screen(name):
        _, raw, pic = capture()
        (dest / (name + '.png')).write_bytes(raw)
        require(pic.crop((160, 180, 1120, 460)).convert('L').getextrema()[1] >= 12,
                f'{name}: check black picture')
        return pic

    def shown(start, target, name):
        stamp, seen, player = wait_shown(start, target, 25)
        time.sleep(.25)
        badge = channel(screen(name))
        require(stamp is not None, f'{name}: expected {target}, saw {seen}')
        require(badge == (f'{target:02}' if target <= 2 else 'other'), f'{name}: wrong badge')
        note(name, player, (stamp-start)/1000, 's')

    def entries():
        return adb('logcat', '-d', '--pid=' + pid, '-v', 'epoch', '-s', TAG + ':D').splitlines()

    def changes(before, commits, stations, cancel=False):
        lines = [line for line in entries() if line not in before]
        selected = [int(m[1]) for line in lines if (m := re.search(rb'\bcommit (\d+)\b', line))]
        playing = [int(m[2]) for line in lines if (m := EVENT.search(line))]
        require(any(re.search(rb'\bpreview 2\b', line) for line in lines), 'Missing preview of 02')
        if cancel:
            require(any(b'cancel preview' in line for line in lines), 'Back did not cancel preview')
        require(selected == commits, f'Expected commits {commits}, got {selected}')
        require(playing == stations, f'Expected playback {stations}, got {playing}')

    try:
        adb('shell', 'setprop', PROP, 'D')
        adb('shell', 'am', 'force-stop', PACKAGE)
        start, _ = timed_shell(f'am start -W -n {PACKAGE}/.TvActivity')
        pid = str(int(adb('shell', 'pidof', PACKAGE).strip()))
        shown(start, 1, 'cold01')

        before = set(entries())
        press('du')
        time.sleep(1.6)
        screen('reverse01')
        changes(before, [], [])
        note('PASS quick Down Up kept 01')

        with ThreadPoolExecutor(max_workers=2) as workers:
            before = set(entries())
            held = workers.submit(hold, 900)
            time.sleep(.30)
            picture = workers.submit(screen, 'held02')
            time.sleep(.20)
            back = press('b')
            elapsed = back - held.result()
            picture.result()
            require(0 < elapsed < 900, f'Back after {elapsed} ms, retry this run')
            time.sleep(1.5)
            screen('cancel01')
            changes(before, [], [], cancel=True)
            note('PASS Back during hold kept 01')

            before = set(entries())
            shown(press('dd'), 3, 'skip03')
            changes(before, [3], [3])
            shown(press('b'), 1, 'back01')
            note('PASS quick Down Down skipped 02, Back restored 01')

            # Leave the 55 ms single-tap window before the second tap. Send
            # the next taps closer together while 02 is still connecting.
            # Check requests as well as frames: a cancelled startup is costly
            # even when the channel never reaches the screen.
            before = set(entries())
            command = 'input keyevent KEYCODE_DPAD_DOWN'
            begin, _ = timed_shell(f'{command}; sleep 0.17; {command}; sleep 0.09; '
                                   f'{command}; sleep 0.03; {command}')
            shown(begin, 5, 'burst05')
            after = [line for line in entries() if line not in before]
            attempted = [int(m[1]) for line in after if (m := re.search(rb'\btune (\d+)\s*$', line))]
            require(attempted == [2, 5], f'Expected only 02 and 05, got {attempted}. Check key timing.')
            changes(before, [2], [5])
            shown(press('b'), 1, 'burst-back01')
            note('PASS spaced Down taps skipped starts of 03 and 04, Back restored 01')

            # Simulate a missing release by withholding it beyond the guard.
            before = set(entries())
            held = workers.submit(hold, 2300)
            time.sleep(1.85)
            early = [line for line in entries() if line not in before and b'commit 2' in line]
            require(early and not held.done(), 'Expected a commit before late release')
            shown(held.result(), 2, 'guard02')
            changes(before, [2], [2])
            shown(press('b'), 1, 'final01')
            note('PASS missing release guarded, late release ignored')
        note('PASS', dest)
    except Exception as exc:
        note('FAILED', exc)
        raise
    finally:
        try:
            if 'pid' in locals():
                (dest / 'player.log').write_bytes(b'\n'.join(entries()) + b'\n')
        finally:
            adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(old))


if __name__ == '__main__':
    if len(sys.argv) != 2 or not re.fullmatch('[a-zA-Z0-9_-]+', sys.argv[1]):
        raise SystemExit('Use python tests/tv_glide.py NEW_LABEL')
    run(sys.argv[1])
