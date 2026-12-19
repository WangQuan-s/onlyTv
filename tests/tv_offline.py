"""Exercise simulated connectivity changes in the 1.9-test APK only.

Run python tests/tv_offline.py run19 with CCTV-1 saved. This simulates the
signal seen by the app. The emulator must remain online for real playback.
Only the LiveTv33 emulator started by .tools/start-tv.ps1 is supported. Never
changes network settings. Production builds have no signal override.
"""
import argparse
import re
import shlex
import time

from tv_startup import ADB
from tv_timing import EVENT, PACKAGE, PROP, ROOT, TAG, adb, capture, screenshots, timed_shell, wait_shown

LAUNCH = f'am start -W -n {PACKAGE}/.TvActivity'
SIGNAL = 'log.tag.OnlyTvOffline'


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def check_device():
    require(ADB[1:] == ['-P', '5049', '-s', 'emulator-5578'], 'Wrong test target')
    for prop, value in [('ro.kernel.qemu', b'1'), ('ro.build.version.sdk', b'33')]:
        require(adb('shell', 'getprop', prop).strip() == value, f'Unexpected {prop}')
    require(b'LiveTv33' in adb('emu', 'avd', 'name').splitlines(), 'Unexpected AVD')
    pkg = adb('shell', 'dumpsys', 'package', PACKAGE)
    version = re.search(rb'\bversionName=(\S+)', pkg)
    require(version and version[1] == b'1.9-test', 'Only the 1.9-test APK may be used')


def key(name):
    return timed_shell('input keyevent KEYCODE_' + name)[0]


def playback_log():
    return [line for line in adb('logcat', '-d', '-s', TAG + ':D').splitlines()
            if EVENT.search(line) or b'video ' in line]


def run(dest, log):
    check_device()
    original = adb('shell', 'getprop', PROP).strip().decode()
    signal = adb('shell', 'getprop', SIGNAL).strip().decode()

    def note(*args):
        print(*args, flush=True)
        print(*args, file=log, flush=True)

    def simulate(offline):
        value = 'D' if offline else 'I'
        start, _ = timed_shell('setprop ' + SIGNAL + ' ' + value)
        require(adb('shell', 'getprop', SIGNAL).strip() == value.encode(), 'Signal override failed')
        note('Simulated offline' if offline else 'Simulated online', start)
        return start

    def shot(label, focus=None):
        time.sleep(.55)
        _, raw, image = capture()
        (dest / (label + '.png')).write_bytes(raw)
        require(image.size == (1280, 720), 'Expected 720p')
        if focus is not None:
            def gold(y):
                r, g, b = image.getpixel((60, y))
                return r > 247 and 202 < g < 218 and 88 < b < 111
            require(gold(289) == (focus == 2) and gold(362) == (focus == 3),
                    f'{label}: expected menu focus {focus}, see screenshot')
        note(label, 'captured')

    def shown(start, target, label):
        stamp, seen, player = wait_shown(start, target, 24)
        require(stamp is not None, f'{label}: expected {target}, saw {seen}')
        note(label, target, player, f'{(stamp-start)/1000:.3f}s')

    def motion(label):
        state, ratio, _ = screenshots(dest, label, 2)
        note(label, state, ratio)
        require(state != 'black', f'{label}: black frame')

    try:
        note('onlyTv 1.9-test, simulated connectivity signal, real media playback')
        adb('shell', 'setprop', PROP, 'D')
        adb('shell', 'am', 'force-stop', PACKAGE)
        simulate(True)
        start, _ = timed_shell(LAUNCH)
        shot('01-offline')
        key('DPAD_DOWN')
        shot('02-offline')
        key('DPAD_CENTER')
        shot('02-menu', 2)
        key('DPAD_DOWN')
        shot('03-highlighted', 3)
        require(not any(int(m[1]) > start for line in playback_log() if (m := EVENT.search(line))),
                'Unexpected playback before reconnect')
        shown(simulate(False), 2, 'auto-resume')
        shot('03-still-highlighted', 3)
        key('BACK')
        shot('menu-dismissed', 0)
        motion('02-recovered')

        simulate(True)
        time.sleep(1.5)
        shot('02-disconnected')
        key('HOME')
        time.sleep(1)
        shot('home')
        before = playback_log()
        simulate(False)
        time.sleep(6)
        shot('home-after-reconnect')
        focus = [line for line in adb('shell', 'dumpsys', 'window').splitlines()
                 if b'mCurrentFocus=' in line]
        require(focus and all(PACKAGE.encode() not in line for line in focus),
                'TV app returned to foreground by itself')
        require(playback_log()[-1:] == before[-1:], 'Playback event while on Home')
        note('No new playback events on Home')
        shown(timed_shell(LAUNCH)[0], 2, 'return')
        motion('02-return')
        shown(key('DPAD_UP'), 1, 'back-to-01')
        motion('01-final')
    except Exception as exc:
        note('FAILED', exc)
        raise
    finally:
        try:
            adb('shell', 'setprop ' + SIGNAL + ' ' + shlex.quote(signal))
        finally:
            adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(original))
    note('PASS')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    args = parser.parse_args()
    if not re.fullmatch(r'[A-Za-z0-9_-]+', args.label):
        parser.error('Use a fresh label of letters, digits, hyphens and underscores')
    folder = ROOT / 'build' / 'quality' / args.label
    folder.mkdir(parents=True, exist_ok=False)
    with (folder / 'offline.log').open('x', encoding='utf-8') as output:
        run(folder, output)
