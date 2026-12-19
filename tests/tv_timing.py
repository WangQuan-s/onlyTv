"""Time cold launch and channel changes on the isolated TV emulator only.

Example: python tests/tv_timing.py run1 1 2 1 19 --timeout 20 --hold 0.5
The first channel must already be saved. Force-stop preserves caches and prefs.
Times start immediately before am/input on device (/proc/uptime, 10 ms steps).
elapsed_s ends at the app's shown event. visible_s is an independent upper
bound through receipt of a screenshot with the channel badge. Inspect the
paired PNGs to check playback. A static scene and a stall can look alike.
"""
import argparse
import math
import re
import shlex
import subprocess
import time
from decimal import Decimal

from PIL import ImageChops
from tv_startup import PACKAGE, ROOT, adb, capture, channel

TAG = 'OnlyTvTiming'
PROP = 'log.tag.' + TAG
EVENT = re.compile(rb'\bshown (\d+) (\d+) (native|web)\s*$')


def command(previous, target, count):
    if previous is not None:
        if (target - previous) % count == 1:
            return 'input keyevent KEYCODE_DPAD_DOWN'
        if (previous - target) % count == 1:
            return 'input keyevent KEYCODE_DPAD_UP'
    # Two digits, including a leading zero, skip the single-digit countdown.
    return 'input keyevent ' + ' '.join('KEYCODE_' + d for d in f'{target:02}')


def timed_shell(cmd):
    output = adb('shell', 'cat /proc/uptime; ' + cmd)
    uptime, _, rest = output.partition(b'\n')
    return int(Decimal(uptime.split()[0].decode()) * 1000), rest


def wait_shown(start, target, timeout):
    deadline = start + round(timeout * 1000)
    limit = time.monotonic() + timeout
    while True:
        now, log = timed_shell('logcat -d -s ' + TAG + ':D')
        other = None
        for line in log.splitlines():
            match = EVENT.search(line)
            if not match:
                continue
            when, channel = int(match[1]), int(match[2])
            if not start + 10 <= when <= deadline:
                continue
            if channel == target:
                return when, channel, match[3].decode()
            other = channel
        if now >= deadline or time.monotonic() >= limit:
            return None, other, ''
        time.sleep(.2)


def screenshots(dest, step, hold, start=None, target=None):
    visible = ''
    def frame(suffix):
        nonlocal visible
        for _ in range(3):
            _, data, image = capture()
            if start is None or suffix:
                break
            seen = channel(image)
            # The pixel classifier distinguishes 01 and 02 only. For other
            # channels combine the badge with the exact app event and PNGs.
            if seen and (target not in (1,2) or seen == f'{target:02}'):
                now = int(Decimal(adb('shell','cat','/proc/uptime').split()[0].decode()) * 1000)
                # Uptime is rounded down to hundredths of a second.
                visible = f'{(now-start+10)/1000:.3f}'
                break
        (dest / f'{step}{suffix}.png').write_bytes(data)
        if image.size != (1280, 720):
            raise ValueError('Expected 1280x720')
        return image.crop((160, 140, 1120, 500)).convert('L')

    first = frame('')
    if hold == 0:
        return ('black' if first.getextrema()[1] < 12 else 'single_frame'), '', visible
    time.sleep(hold)
    last = frame('-later')
    delta = ImageChops.difference(first, last)
    ratio = sum(delta.histogram()[12:]) / (delta.width * delta.height)
    if min(first.getextrema()[1], last.getextrema()[1]) < 12:
        state = 'black'
    else:
        state = 'motion' if ratio >= .01 else 'check_static'
    return state, f'{ratio:.2%}', visible


def run(args, count):
    if adb('shell', 'getprop', 'ro.kernel.qemu').strip() != b'1':
        raise RuntimeError('Expected the isolated TV emulator')
    version = re.search(rb'versionName=(\S+)', adb('shell', 'dumpsys', 'package', PACKAGE))
    if not version:
        raise RuntimeError('APK must already be installed')
    dest = ROOT / 'build' / 'quality' / args.label
    dest.mkdir(parents=True, exist_ok=False)
    old = adb('shell', 'getprop', PROP).strip().decode()
    print('Version', version[1].decode(), 'output', dest, flush=True)
    previous = None
    try:
        adb('shell', 'setprop', PROP, 'D')
        adb('shell', 'am', 'force-stop', PACKAGE)
        with (dest / 'timings.tsv').open('x', encoding='utf-8') as log:
            print(f'# version {version[1].decode()} timeout={args.timeout} hold={args.hold}', file=log)
            print('step\tcommand\ttarget\tseen\tplayer\tstart_ms\tshown_ms\telapsed_s'
                  '\tstatus\tpicture\tchanged\tvisible_s\terror', file=log)
            for i, target in enumerate(args.channels):
                step = f'{i:02}-{"cold" if not i else "to"}{target:02}'
                cmd = (command(previous, target, count) if i else
                       f'am start -W -n {PACKAGE}/.TvActivity')
                previous = start = shown = seen = None
                player = elapsed = picture = changed = visible = error = ''
                status = 'error'
                try:
                    start, _ = timed_shell(cmd)
                    shown, seen, player = wait_shown(start, target, args.timeout)
                    status = 'wrong_channel' if seen is not None else 'timeout'
                    if shown is not None:
                        previous = target
                        elapsed = f'{(shown - start) / 1000:.3f}'
                        status = 'shown'
                    picture, changed, visible = screenshots(
                        dest, step, args.hold if shown else 0, start if shown else None, target)
                    if shown and not visible:
                        status = 'no_badge'
                except (subprocess.SubprocessError, OSError, ValueError, ArithmeticError,
                        IndexError) as exc:
                    error = ' '.join(str(exc).split())
                    status = 'error'
                row = (step, cmd, target, seen, player, start, shown, elapsed, status,
                       picture, changed, visible, error)
                line = '\t'.join('' if x is None else str(x) for x in row)
                print(line, flush=True)
                print(line, file=log, flush=True)
    finally:
        adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(old))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    parser.add_argument('channels', nargs='+', type=int)
    parser.add_argument('--timeout', type=float, default=20)
    parser.add_argument('--hold', type=float, default=.5)
    args = parser.parse_args()
    if not re.fullmatch(r'[a-zA-Z0-9_-]+', args.label):
        parser.error('use letters, digits, hyphens and underscores only')
    stations = (ROOT / 'app/assets/channels.tsv').read_text(encoding='utf-8').splitlines()
    count = sum(bool(line.strip()) and not line.startswith('[') for line in stations)
    if not all(1 <= channel <= count for channel in args.channels):
        parser.error(f'expected channel numbers from 1 to {count}')
    if not (0 < args.timeout < math.inf and 0 <= args.hold < math.inf):
        parser.error('expected positive timeout and non-negative hold')
    run(args, count)
