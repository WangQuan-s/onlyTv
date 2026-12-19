"""Observe selected direct streams after a switch on the isolated 720p TV.
Start with 01 saved. Example: python tests/tv_stability.py steady113 2 21 1
"""
import argparse
import csv
import re
import shlex

from tv_live import ADB, PACKAGE, PROP, ROOT, adb, measure, summarize, timed_shell, wait_shown
from tv_channels import command, station_rows


def run(label, stations, seconds):
    if (ADB[1:] != ['-P', '5049', '-s', 'emulator-5578'] or
            adb('shell', 'getprop', 'ro.kernel.qemu').strip() != b'1' or
            b'LiveTv33' not in adb('emu', 'avd', 'name').splitlines()):
        raise RuntimeError('Expected the dedicated TV emulator on port 5049')
    version = re.search(rb'\bversionName=(\S+)', adb('shell', 'dumpsys', 'package', PACKAGE))
    if not version or version[1] != b'1.15':
        raise RuntimeError('Use the 1.15 release APK')
    items = dict(station_rows())
    if any(n not in items or not items[n][-1].endswith('.m3u8') for n in stations):
        raise RuntimeError('Use direct channels only')
    dest = ROOT/'build'/'quality'/label
    dest.mkdir(parents=True, exist_ok=False)
    old = adb('shell', 'getprop', PROP).strip().decode()
    try:
        adb('shell', 'setprop', PROP, 'D')
        adb('shell', 'am', 'force-stop', PACKAGE)
        start, _ = timed_shell(f'am start -W -n {PACKAGE}/.TvActivity')
        pid = int(adb('shell', 'pidof', PACKAGE).strip())
        current = 1
        shown, seen, method = wait_shown(start, current, 30)
        if not shown or method != 'native':
            raise RuntimeError(f'Expected native 01, got {seen}, {method}')
        with (dest/'results.tsv').open('x', encoding='utf-8', newline='') as stats:
            writer = None
            for index, n in enumerate(stations):
                if n != current:
                    start, _ = timed_shell(command(current, n, tuple(items)))
                    shown, seen, method = wait_shown(start, n, 25)
                    if not shown or method != 'native':
                        raise RuntimeError(f'Expected native {n}, got {seen}, {method}')
                current = n
                folder = dest/f'{index:02}-{n:02}'
                folder.mkdir()
                rows = measure(folder, start, shown, seconds, pid, False, n)
                report = dict(channel=n, startup_ms=shown-start,
                              duplicates=sum(r[1]=='duplicate' for r in rows),
                              recovered=sum(r[1]=='recovered' for r in rows),
                              buffering=sum(r[1]=='buffering' for r in rows),
                              **summarize(rows))
                if writer is None:
                    writer = csv.DictWriter(stats, fieldnames=report, delimiter='\t')
                    writer.writeheader()
                writer.writerow(report)
                stats.flush()
                print(report, flush=True)
                last = max((r[0] for r in rows if r[1]=='video'), default=-1)
                if report['shown_events']!=1 or report['web_fallback'] or last < seconds*1000-6000:
                    raise RuntimeError('Stream restarted or video statistics stopped, inspect live.tsv')
    finally:
        try:
            adb('shell', 'am', 'force-stop', PACKAGE)
        finally:
            adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(old))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    parser.add_argument('stations', type=int, nargs='+')
    parser.add_argument('--seconds', type=int, default=35)
    args = parser.parse_args()
    if (not re.fullmatch(r'[a-zA-Z0-9_-]+', args.label) or args.seconds < 6 or args.stations[-1]!=1
            or any(a==b for a,b in zip(args.stations,args.stations[1:]))):
        parser.error('Use a fresh label, at least 6 seconds, distinct adjacent channels, finish on 1')
    run(args.label, args.stations, args.seconds)
