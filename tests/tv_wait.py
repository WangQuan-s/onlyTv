"""Offline failover test on LiveTv33. No live media, device network changes or PIL.

    python tests/tv_wait.py --build
    .tools/platform-tools/adb.exe -P 5049 -s emulator-5578 install -r build/onlyTv-1.18-wait.apk
    python tests/tv_wait.py wait118

The fixture has a distinct package, signing key, preferences and no permissions.
It exercises the real switch timers and controls, not decoding or network quality.
"""
import argparse
from pathlib import Path
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from types import SimpleNamespace
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / 'app'
ANDROID = '{http://schemas.android.com/apk/res/android}'
PACKAGE = 'cn.jiankan.livetv.wait'
VERSION = ET.parse(APP / 'AndroidManifest.xml').getroot().get(ANDROID + 'versionName') + '-wait'


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def prepare(stage):
    """Make two narrow injection points in a private copy, leaving the app intact."""
    tree = ET.parse(APP / 'AndroidManifest.xml')
    manifest = tree.getroot()
    manifest.set('package', PACKAGE)
    manifest.set(ANDROID + 'versionName', VERSION)
    for permission in manifest.findall('uses-permission'):
        manifest.remove(permission)
    application = manifest.find('application')
    application.set(ANDROID + 'label', 'onlyTv wait test')
    application.set(ANDROID + 'name', 'cn.jiankan.livetv.WaitApp')
    application.find('activity').set(ANDROID + 'name', 'cn.jiankan.livetv.TvActivity')
    ET.register_namespace('android', ANDROID[1:-1])
    source = stage / 'app/src'
    source.mkdir(parents=True)
    tree.write(stage / 'app/AndroidManifest.xml', encoding='utf-8')
    for folder in ('res', 'assets'):
        shutil.copytree(APP / folder, stage / 'app' / folder)
    shutil.copyfile(ROOT / 'tests/fixtures/WaitApp.java', source / 'WaitApp.java')
    hooks = {
        'LivePlayer': ('view.loadUrl(url);', 'WaitApp.stall(view,url,station.no);'),
        'Guide': ('super.onDraw(c);', 'super.onDraw(c); WaitApp.frame(this,list);'),
    }
    for file in (APP / 'src').rglob('*.java'):
        if file.stem in {'NetworkState', 'DirectPlayer', 'OpeningPlaylist', 'TvPage',
                          'FirstRefresh', 'GuardedSpeed', 'LiveWindowSource', 'LiveRenderers'}:
            continue
        code = file.read_text(encoding='utf-8')
        if file.stem in hooks:
            before, after = hooks.pop(file.stem)
            require(code.count(before) == 1, f'Update hook for {file.name}')
            code = code.replace(before, after)
        (source / file.name).write_text(code, encoding='utf-8')
    require(not hooks, f'Missing fixture hooks: {list(hooks)}')


def build():
    sys.path.insert(0, str(ROOT / 'tools'))
    import build as builder
    # Reuse the SDK pipeline without loading Media3 or using the release key.
    builder.ROOT = builder.work
    builder.media_deps = SimpleNamespace(jars=lambda: [], classpath=lambda sdk, jars: str(sdk),
                                         add_notices=lambda apk: None)
    with tempfile.TemporaryDirectory(dir=builder.work) as scratch:
        prepare(Path(scratch))
        os.chdir(scratch)
        try:
            builder.build()
        finally:
            os.chdir(ROOT)


def adb(*args):
    return subprocess.check_output([ROOT / '.tools/platform-tools/adb.exe', '-P', '5049',
                                    '-s', 'emulator-5578', *args], timeout=45)


def run(label):
    require(adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1', 'Expected emulator')
    require(adb('shell', 'getprop', 'ro.build.version.sdk').strip() == b'33', 'Expected API 33')
    require(b'LiveTv33' in adb('emu', 'avd', 'name').splitlines(), 'Expected LiveTv33')
    pkg = adb('shell', 'dumpsys', 'package', PACKAGE)
    require(b'versionName=' + VERSION.encode() in pkg.split(), f'Install {VERSION} fixture first')
    dest = ROOT / 'build/quality' / label
    dest.mkdir(parents=True, exist_ok=False)

    def note(message):
        print(message, flush=True)
        with (dest / 'test.log').open('a', encoding='utf-8') as log:
            print(message, file=log)

    def shot(name):
        image = adb('exec-out', 'screencap', '-p')
        require(image.startswith(b'\x89PNG'), 'Expected PNG')
        (dest / (name + '.png')).write_bytes(image)

    def wait(event, number, timeout=5):
        deadline = time.monotonic() + timeout
        while True:
            trace = adb('logcat', '-d', '--pid=' + pid, '-v', 'raw', '-s', 'OnlyTvWait:I')
            (dest / (case + '.log')).write_bytes(trace)
            match = re.search(fr'^{event} {number} (\d+)\s*$'.encode(), trace, re.M)
            if match:
                return int(match[1])
            if time.monotonic() >= deadline:
                raise RuntimeError(f'{case}: missing {event} {number}, inspect {case}.log')
            time.sleep(.16)

    try:
        for case in ('back', 'deadline'):
            adb('shell', 'am', 'force-stop', PACKAGE)
            adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/cn.jiankan.livetv.TvActivity')
            pid = str(int(adb('shell', 'pidof', PACKAGE)))
            start = wait('start', 2)
            web = wait('web', 2)
            offer = wait('offer', 21, 6)
            note(f'{case}: web at {web-start} ms, Back to 21 offered at {offer-start} ms')
            require(start < web < offer and 4900 <= offer-start <= 5750, 'Unexpected hint timing')
            if case == 'back':
                shot('offer21')
                key, target = 'BACK', 21
            else:
                error = wait('error', 2, 18)
                note(f'Error screen at {error-start} ms from initial tune')
                require(19250 <= error-start <= 20750, 'Unexpected end-to-end timeout')
                shot('error02')
                key, target = 'DPAD_DOWN', 3
            adb('shell', 'input', 'keyevent', 'KEYCODE_' + key)
            wait('shown', target)
            shot(f'after-{key}')
            note(f'{key} reached simulated channel {target}')
        note('PASS: offline UI and timing only')
    except Exception as exc:
        note(f'FAILED: {exc}')
        shot('failure')
        raise
    finally:
        adb('shell', 'am', 'force-stop', PACKAGE)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--build', action='store_true')
    parser.add_argument('label', nargs='?')
    args = parser.parse_args()
    if args.build and not args.label:
        build()
    elif not args.build and re.fullmatch('[a-zA-Z0-9_-]+', args.label or ''):
        run(args.label)
    else:
        parser.error('Use --build or a fresh label')
