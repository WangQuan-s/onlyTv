"""Drop a working direct channel twice on the network-test APK.
Confirm a native retry, then a *real* backup picture. Never change the
machine's connectivity. Run with CCTV-1 saved on LiveTv33 only.
"""
import argparse
import re
import shlex
import time
from decimal import Decimal

from tv_offline import DROP, SIGNAL, LAUNCH, check_device, require, key
from tv_timing import EVENT, PACKAGE, PROP, ROOT, TAG, adb, screenshots, timed_shell, wait_shown


def run(label):
    check_device()
    folder = ROOT / 'build' / 'quality' / label
    folder.mkdir(parents=True, exist_ok=False)
    old = {prop: adb('shell', 'getprop', prop).strip().decode() for prop in (PROP, SIGNAL, DROP)}

    def note(*parts):
        print(*parts, flush=True)
        with (folder / 'backup.log').open('a', encoding='utf-8') as output:
            print(*parts, file=output)

    def entries():
        return adb('logcat', '-d', f'--pid={pid}', '-v', 'epoch', '-s', TAG + ':D').splitlines()

    def shown(start, number, expected):
        stamp, seen, route = wait_shown(start, number, 85 if expected == 'web' else 25)
        require(stamp is not None and route == expected,
                f'Expected {number} on {expected}, got {seen} on {route}')
        return stamp

    def drop():
        # Wait for a new debug sample with the previous injection deactivated.
        # Each injection only affects the next progress sample, not the network.
        time.sleep(3.4)
        before = set(entries())
        start, _ = timed_shell('setprop ' + DROP + ' D')
        until = time.monotonic()+9
        try:
            while time.monotonic() < until:
                for line in entries():
                    if line not in before and b'signal drop' in line:
                        return start, Decimal(line.split()[0].decode())
                time.sleep(.12)
            raise RuntimeError('No new simulated connection fault')
        finally:
            adb('shell','setprop', DROP, 'I')

    try:
        adb('shell', 'am', 'force-stop', PACKAGE)
        adb('shell', 'setprop', SIGNAL, 'I')
        adb('shell', 'setprop', DROP, 'I')
        adb('shell', 'setprop', PROP, 'D')
        start, _ = timed_shell(LAUNCH)
        pid = int(adb('shell', 'pidof', PACKAGE))
        note('startup_ms', shown(start, 1, 'native') - start)
        for route in ('native','web'):
            start, fault = drop()
            stamp = shown(start, 1, route)
            logs = entries()
            mark = next(line for line in logs if (match := EVENT.search(line)) and int(match[1]) == stamp)
            note('fault_to_picture_s', route, Decimal(mark.split()[0].decode())-fault)
            picture, ratio, visible = screenshots(folder,route,2.0,start,1)
            note(route, picture, ratio)
            require(visible and picture != 'black', 'Missing fallback picture or badge')
        logs = entries()
        require(sum(b'native reconnect 1' in line for line in logs)==1, 'Unexpected reconnect count')
        require(sum(b'signal drop' in line for line in logs)==2, 'Unexpected drop count')
        (folder/'timing.log').write_bytes(b'\n'.join(logs)+b'\n')
        shown(key('DPAD_DOWN'),2,'native')
        shown(key('DPAD_UP'),1,'native')
        note('PASS backup and return to direct playback')
    finally:
        adb('shell', 'am', 'force-stop', PACKAGE)
        for prop, value in old.items():
            adb('shell', 'setprop ' + prop + ' ' + shlex.quote(value))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    args = parser.parse_args()
    if not re.fullmatch('[a-zA-Z0-9_-]+', args.label):
        parser.error('Use a fresh directory name')
    run(args.label)
