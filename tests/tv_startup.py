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
from xml.etree import ElementTree

from PIL import Image, ImageChops
from tv_badge import channel

ROOT = Path(__file__).resolve().parents[1]
ADB = [str(ROOT / '.tools/platform-tools/adb.exe'), '-P', '5049', '-s', 'emulator-5578']
PACKAGE = 'cn.jiankan.livetv'
RELEASE = ElementTree.parse(ROOT/'app/AndroidManifest.xml').getroot().attrib[
    '{http://schemas.android.com/apk/res/android}versionName']


def require_version(pkg, suffix=''):
    expected = RELEASE + suffix
    if b'versionName=' + expected.encode() not in pkg.split():
        raise RuntimeError(f'Install onlyTv {expected} on the test emulator first')


def adb(*args):
    return subprocess.check_output([*ADB, *args], timeout=45)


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


def verify_motion(dest, label, start):
    frames = []
    for after in (2, 5):
        time.sleep(max(0, start + after - time.perf_counter()))
        stamp, raw, pic = capture()
        (dest / f'{label}-plus{after}.png').write_bytes(raw)
        frames.append(pic.crop((160, 140, 1120, 500)).convert('L'))
    delta = ImageChops.difference(*frames)
    changed = sum(delta.histogram()[12:]) / (delta.width * delta.height)
    result = f'{label} picture change by +{stamp-start:.1f}s: {changed:.2%}'
    if any(frame.getextrema()[1] < 12 for frame in frames):
        result += ' (black frame, check playback manually)'
    elif changed < .01:
        result += ' (inspect for a static scene or stalled player)'
    print(result, flush=True)
    with (dest / 'timings.tsv').open('a', encoding='utf-8') as log:
        log.write('# ' + result + '\n')


def run(label, resume=False):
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
    launch = ('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.TvActivity')
    cold = measure(dest, 'cold01', '01', launch)
    if resume:
        verify_motion(dest, 'cold01', cold)
        adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
        time.sleep(3)
        _, raw, pic = capture()
        if channel(pic):
            raise RuntimeError('Home did not dismiss the app')
        (dest / 'home.png').write_bytes(raw)
        returned = measure(dest, 'resume01', '01', launch)
        verify_motion(dest, 'resume01', returned)
    measure(dest, 'to02', '02', ('shell', 'input', 'keyevent', 'KEYCODE_DPAD_DOWN'))
    back = measure(dest, 'back01', '01', ('shell', 'input', 'keyevent', 'KEYCODE_DPAD_UP'))
    # Compare two frames after the badge timeout. Avoid the overlay and logo.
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
    parser.add_argument('--resume', action='store_true', help='also time a brief trip to Home and check motion')
    args = parser.parse_args()
    if not re.fullmatch(r'[a-zA-Z0-9_-]+', args.label):
        parser.error('use letters, digits, hyphens and underscores only')
    run(args.label, args.resume)
