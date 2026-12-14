"""Time an installed build on the isolated 720p TV, with CCTV-1 saved as last channel.

Use a new label for each run, e.g. python tests/tv_startup.py v15-run1.
Process cold start preserves the app's cache and preferences. Each result includes
the command and screen capture time up to the first confirmed channel badge.
"""
import argparse
import io
import re
import subprocess
import time
from pathlib import Path

from PIL import Image, ImageChops

ROOT = Path(__file__).resolve().parents[1]
ADB = [str(ROOT / '.tools/platform-tools/adb.exe'), '-P', '5049', '-s', 'emulator-5578']
PACKAGE = 'cn.jiankan.livetv'


def adb(*args):
    return subprocess.check_output([*ADB, *args], timeout=45)


def channel(pic):
    """Recognize both digits on the app's stationary gold badge, even over video."""
    if pic.size != (1280, 720):
        raise ValueError(f'Expected 1280x720, got {pic.size}')
    for x in (66, 128):
        for y in (608, 631, 644):
            r, g, b = pic.getpixel((x, y))[:3]
            if not (r > 247 and 202 < g < 217 and 88 < b < 111):
                return None
    def ink(x, y):
        return pic.getpixel((x, y))[0] < 120
    if not (ink(81, 625) and ink(93, 625) and ink(87, 614)
            and ink(87, 637) and not ink(87, 625)):
        return 'other'
    # The narrow stem of 1 and the wide base and upper curve of 2.
    if ink(109, 621) and ink(109, 632) and not ink(102, 636) and not ink(115, 636):
        return '01'
    if ink(114, 619) and ink(104, 632) and ink(102, 636) and ink(115, 636):
        return '02'
    return 'other'


def capture():
    data = adb('exec-out', 'screencap', '-p')
    when = time.perf_counter()
    with Image.open(io.BytesIO(data)) as pic:
        return when, data, pic.convert('RGB')


def measure(dest, label, expected, command):
    started = time.perf_counter()
    adb(*command)
    seen = set()
    while True:
        stamp, raw, pic = capture()
        elapsed = stamp - started
        badge = channel(pic)
        if badge == expected:
            (dest / f'{label}.png').write_bytes(raw)
            break
        if badge not in seen:
            (dest / f'{label}-before-{badge or "unmarked"}.png').write_bytes(raw)
            seen.add(badge)
        if elapsed > 90 or (badge and label == 'cold01'):
            (dest / f'{label}-failure.png').write_bytes(raw)
            raise RuntimeError(f'{label}: expected {expected}, saw {badge} after {elapsed:.2f}s')
        time.sleep(.24)
    line = f'{label}\t{" ".join(command)}\t{badge}\t{elapsed:.2f}'
    print(line, flush=True)
    with (dest / 'timings.tsv').open('a', encoding='utf-8') as log:
        log.write(line + '\n')
    return stamp


def run(label):
    if adb('shell', 'getprop', 'ro.kernel.qemu').strip() != b'1':
        raise RuntimeError('Expected the isolated TV emulator')
    dest = ROOT / 'build' / 'quality' / label
    dest.mkdir(parents=True, exist_ok=False)
    pkg = adb('shell', 'dumpsys', 'package', PACKAGE).decode(errors='replace')
    version = re.search(r'versionName=(\S+)', pkg)
    if not version:
        raise RuntimeError('APK must already be installed')
    print('Version', version[1], 'output', dest, flush=True)
    (dest / 'timings.tsv').write_text(
        f'# version {version[1]}\nstep\tcommand\tbadge\telapsed_s\n', encoding='utf-8')
    adb('shell', 'am', 'force-stop', PACKAGE)
    measure(dest, 'cold01', '01', ('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.TvActivity'))
    measure(dest, 'to02', '02', ('shell', 'input', 'keyevent', 'KEYCODE_DPAD_DOWN'))
    back = measure(dest, 'back01', '01', ('shell', 'input', 'keyevent', 'KEYCODE_DPAD_UP'))
    # Compare two frames after the 4.9s badge timeout. Avoid the overlay and logo.
    frames = []
    for after in (7, 10):
        time.sleep(max(0, back + after - time.perf_counter()))
        stamp, raw, pic = capture()
        (dest / f'back01-plus{after}.png').write_bytes(raw)
        frames.append(pic.crop((160, 140, 1120, 500)).convert('L'))
    delta = ImageChops.difference(*frames)
    changed = sum(delta.histogram()[12:]) / (delta.width * delta.height)
    result = f'Picture change after return at +{stamp-back:.1f}s: {changed:.2%}'
    if changed < .01:
        result += ' (inspect snapshots for a static scene or stalled player)'
    print(result, flush=True)
    with (dest / 'timings.tsv').open('a', encoding='utf-8') as log:
        log.write('# ' + result + '\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label', help='new folder under build/quality')
    args = parser.parse_args()
    if not re.fullmatch(r'[a-zA-Z0-9_-]+', args.label):
        parser.error('use letters, digits, hyphens and underscores only')
    run(args.label)
