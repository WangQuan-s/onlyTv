"""Check slow restore, Back, Hunan and recents on the isolated TV.

Run python tests/tv_slow_return.py NEW_LABEL with release 1.15 installed
and CCTV-1 saved as the last successful channel. Requires Hunan Movie
to take over five seconds on cold launch. Inspect slow49.png for the
slow connection message and the offer to return to CCTV-1.
"""
import re
import shlex
import sys
import time

from tv_badge import channel, is_gold
from tv_startup import ADB
from tv_timing import EVENT, PACKAGE, PROP, ROOT, TAG, adb, capture, screenshots, timed_shell, wait_shown


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def run(label):
    require(ADB[1:] == ['-P', '5049', '-s', 'emulator-5578'], 'Wrong test target')
    require(adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1', 'Expected emulator')
    require(b'LiveTv33' in adb('emu', 'avd', 'name').splitlines(), 'Expected LiveTv33')
    pkg = adb('shell', 'dumpsys', 'package', PACKAGE)
    require(re.search(rb'\bversionName=1\.15\s', pkg), 'Install release 1.15 first')
    dest = ROOT / 'build' / 'quality' / label
    dest.mkdir(parents=True, exist_ok=False)
    old = adb('shell', 'getprop', PROP).strip().decode()
    keys = dict(c='DPAD_CENTER', u='DPAD_UP', d='DPAD_DOWN', b='BACK',
                l='DPAD_LEFT', r='DPAD_RIGHT')

    def note(*args):
        print(*args, flush=True)
        with (dest / 'test.log').open('a', encoding='utf-8') as log:
            print(*args, file=log)

    def launch():
        adb('shell', 'am', 'force-stop', PACKAGE)
        return timed_shell(f'am start -W -n {PACKAGE}/.TvActivity')[0]

    def press(sequence):
        return timed_shell('input keyevent ' + ' '.join('KEYCODE_' + keys[k] for k in sequence))[0]

    def screen(name, focus=None):
        if focus is not None:
            time.sleep(.45)
        _, raw, image = capture()
        (dest / (name + '.png')).write_bytes(raw)
        if focus is not None:
            rows = [i for i in range(6) if is_gold(image, 60, 216 + i * 73)]
            require(rows == [focus], f'{name}: expected row {focus}, got {rows}')
        return image

    def shown(start, target, name, hold=0):
        stamp, seen, player = wait_shown(start, target, 45 if target == 49 else 25)
        if stamp is None:
            screen(name + '-failure')
            raise RuntimeError(f'{name}: expected {target}, saw {seen}')
        state, change, visible = screenshots(dest, name, hold, start, target)
        note(name, target, player, 'shown_s', round((stamp-start)/1000, 3),
             'visible_s', visible, state, change)
        require(visible and state != 'black', f'{name}: missing badge or black frame')
        if hold and state == 'check_static':
            state, change, _ = screenshots(dest, name + '-repeat', 3)
            note(name, 'second motion check', state, change)
            require(state == 'motion', f'{name}: no clear picture change, inspect the PNGs')

    def still_loading(start, back=None):
        for line in adb('logcat', '-d', '-s', TAG + ':D').splitlines():
            event = EVENT.search(line)
            if event and int(event[1]) >= start and (back is None or
                    int(event[1]) < back or int(event[2]) != 1):
                raise RuntimeError(f'Channel {int(event[2])} started before Back. '
                                   'Slow restore unavailable, repeat from CCTV-1.')

    try:
        adb('shell', 'setprop', PROP, 'D')
        shown(launch(), 1, 'start01')
        press('crr')
        screen('select49', 0)
        shown(press('c'), 49, 'watch49', 2)

        start = launch()
        # Wait from Activity display, not process creation. The app's five
        # second threshold starts during onResume.
        time.sleep(5.4)
        image = screen('slow49')
        still_loading(start)
        require(channel(image) is None, 'Hunan Movie already visible before Back')
        require(any(is_gold(image, x, y) for x in range(380, 900, 2)
                    for y in range(510, 557, 2)), 'No return hint, inspect slow49.png')
        back = press('b')
        note('Back pressed', round((back-start)/1000, 3), 's after relaunch command')
        still_loading(start, back)
        shown(back, 1, 'back01', 4)

        menu = press('crr')
        screen('hunan', 0)
        now, _ = timed_shell('true')
        time.sleep(max(0, 3 - (now-menu)/1000))
        shown(press('c'), 49, 'hunan49')
        shown(press('d'), 50, 'hunan50')
        # Recents: 50, 49, 01. Left initially highlights the previous one.
        press('l')
        screen('recent49', 1)
        press('d')
        screen('recent01', 2)
        shown(press('c'), 1, 'final01', 2)
        note('PASS', dest)
    except Exception as exc:
        note('FAILED', exc)
        raise
    finally:
        adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(old))


if __name__ == '__main__':
    if len(sys.argv) != 2 or not re.fullmatch('[a-zA-Z0-9_-]+', sys.argv[1]):
        raise SystemExit('Use python tests/tv_slow_return.py NEW_LABEL')
    run(sys.argv[1])
