"""Verify holding CCTV-1 while tuning Hunan Movie. Start with 01 saved.

Run python tests/tv_hold.py NEW_LABEL on the isolated TV with release from the current manifest.
Inspect holding01.png to confirm the programme remains visible while waiting.
"""
import re
import shlex
import sys
import time
from decimal import Decimal

from tv_badge import is_gold
from tv_slow_return import require
from tv_startup import ADB, require_version
from tv_timing import EVENT, PACKAGE, PROP, ROOT, TAG, adb, capture, screenshots, timed_shell, wait_shown


def run(label):
    require(ADB[1:] == ['-P', '5049', '-s', 'emulator-5578'], 'Wrong test target')
    require(adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1', 'Expected emulator')
    require(b'LiveTv33' in adb('emu', 'avd', 'name').splitlines(), 'Expected LiveTv33')
    pkg = adb('shell', 'dumpsys', 'package', PACKAGE)
    require_version(pkg)
    dest = ROOT / 'build' / 'quality' / label
    dest.mkdir(parents=True, exist_ok=False)
    old = adb('shell', 'getprop', PROP).strip().decode()
    keys = dict(c='DPAD_CENTER', r='DPAD_RIGHT', b='BACK', l='DPAD_LEFT')

    def note(*args):
        print(*args, flush=True)
        with (dest / 'test.log').open('a', encoding='utf-8') as log:
            print(*args, file=log)

    def press(seq):
        return timed_shell('input keyevent ' + ' '.join('KEYCODE_' + keys[k] for k in seq))[0]

    def select49(name):
        press('crr')
        time.sleep(.2)
        _, raw, pic = capture()
        (dest / (name + '.png')).write_bytes(raw)
        require(is_gold(pic, 60, 216), 'Hunan Movie row not selected')
        return press('c')

    def shown(start, target, name):
        stamp, seen, player = wait_shown(start, target, 45 if target == 49 else 20)
        require(stamp is not None, f'{name}: expected {target}, saw {seen}')
        state, change, visible = screenshots(dest, name, 1.5, start, target)
        note(name, player, 'shown_s', (stamp-start)/1000, 'visible_s', visible, state, change)
        require(visible and state != 'black', f'{name}: missing badge or black frame')
        require(player == ('native' if target == 1 else 'web'), f'{name}: unexpected player')

    def entries():
        return adb('logcat', '-d', '--pid=' + pid, '-v', 'epoch', '-s', TAG + ':D').splitlines()

    def held(before, marker):
        lines = [line for line in entries() if line not in before]
        times = []
        for msg in (b'hold start 49', marker):
            hits = [line for line in lines if msg in line]
            require(len(hits) == 1, f'Expected one {msg.decode()} event, got {len(hits)}')
            note(hits[0].decode(errors='replace'))
            times.append(Decimal(hits[0].split()[0].decode()))
        require(times[1] >= times[0], 'Invalid hold event ordering')
        note(marker.decode(), 'held_s', times[1]-times[0])
        events = [m for line in lines if (m := EVENT.search(line))]
        if marker == b'hold end 49':
            end = re.search(rb'hold end 49 atMs (\d+)', hits[0])
            preheat = [m[1] for line in lines if (m := re.search(rb'mango preheat 49 (hit|miss)',line))]
            require(end and events and preheat, 'Missing handoff, preheat or shown event')
            # Both timestamps use elapsedRealtime. This gap ends at the
            # app's frame confirmation, not at the later screenshot.
            gap = int(events[0][1]) - int(end[1])
            require(gap >= 0, 'Picture before handoff')
            note('preheat', preheat[0].decode(), 'handoff_to_shown_s', gap / 1000)
        return [int(m[2]) for m in events]

    try:
        adb('shell', 'setprop', PROP, 'D')
        adb('shell', 'am', 'force-stop', PACKAGE)
        start, _ = timed_shell(f'am start -W -n {PACKAGE}/.TvActivity')
        pid = str(int(adb('shell', 'pidof', PACKAGE).strip()))
        shown(start, 1, 'start01')
        before = set(entries())
        start = select49('menu-cancel')
        # The shared Hunan page can be ready in just a few seconds.
        _, raw, _ = capture()
        back = press('b')
        (dest / 'holding01.png').write_bytes(raw)
        note('Back pressed after', (back-start)/1000, 's including screenshot')
        shown(back, 1, 'cancel01')
        require(held(before, b'hold cancel 1') == [1], 'Unexpected tune during cancellation')

        before = set(entries())
        shown(select49('menu-complete'), 49, 'watch49')
        require(held(before, b'hold end 49') == [49], 'Unexpected tune while awaiting Hunan Movie')
        press('l')
        time.sleep(.4)
        shown(press('c'), 1, 'recent01')
        note('PASS', dest)
    except Exception as exc:
        note('FAILED', exc)
        raise
    finally:
        adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(old))


if __name__ == '__main__':
    if len(sys.argv) != 2 or not re.fullmatch('[a-zA-Z0-9_-]+', sys.argv[1]):
        raise SystemExit('Use python tests/tv_hold.py NEW_LABEL')
    run(sys.argv[1])
