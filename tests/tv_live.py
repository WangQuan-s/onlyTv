"""Measure a cold start on CCTV-1, then sample Media3 live playback.

python tests/tv_live.py run19 --seconds 55

Use the isolated 720p TV with CCTV-1 saved. Outputs go to build/quality/LABEL.
Offsets use the feed's programme timestamps. Steady samples start 20 seconds
after shown. A still screenshot pair alone does not indicate a playback gap.
"""
import argparse
import csv
import re
import shlex
import time
from decimal import Decimal
from statistics import median

from PIL import ImageChops

from tv_startup import ADB, PACKAGE, ROOT, adb, capture, channel
from tv_timing import EVENT, PROP, TAG, timed_shell, wait_shown

VIDEO = re.compile(rb'\bvideo (\d+x\d+) offsetMs (-?\d+) bufferMs (\d+) lastFrameMs (\d+)')
PACE = re.compile(rb'\bpace ([\d.]+)')
GAP = re.compile(rb'\bgapMs (\d+)\b')
BUFFERING = re.compile(rb'\brebuffer start\b')
RESUMED = re.compile(rb'\brebufferMs (\d+)\b')
REPEAT = re.compile(rb'\bplaylist repeated waitMs (\d+)\b')
EXTRA = re.compile(rb'\bplaylist last chance (\d+)\b')
RECOVERY = re.compile(rb'\bplaylist recoveredMs (\d+)\b')
EPOCH = re.compile(rb'^\s*(\d+\.\d+)')


def measure(dest, start, shown, duration, pid, capture_frames=True, station=1):
    # Keep the first samples even if other apps cause logcat to rotate.
    records = {}
    with (dest / 'screens.tsv').open('w', encoding='utf-8', newline='') as out:
        writer = csv.writer(out, delimiter='\t')
        writer.writerow(['file', 'seconds_after_shown', 'badge', 'picture', 'changed_pct'])
        previous = None
        for target in sorted({0, min(4, duration), *range(10, duration, 10), duration}):
            now, _ = timed_shell('true')
            time.sleep(max(0, target - (now - shown) / 1000))
            if capture_frames:
                _, data, pic = capture()
            now, lines = timed_shell(f'logcat -d --pid={pid} -v epoch -s {TAG}:D')
            for line in lines.splitlines():
                if (match := EPOCH.match(line)) and (
                        VIDEO.search(line) or GAP.search(line) or EVENT.search(line)
                        or BUFFERING.search(line) or RESUMED.search(line)
                        or REPEAT.search(line) or EXTRA.search(line) or RECOVERY.search(line)):
                    records[line] = int(Decimal(match[1].decode()) * 1000)
            if not capture_frames:
                continue
            name = f'frame-{target:03}.png'
            (dest / name).write_bytes(data)
            crop = pic.crop((160, 140, 1120, 500)).convert('L')
            changed = ''
            state = 'initial'
            if previous is not None:
                delta = ImageChops.difference(previous, crop)
                pct = 100 * sum(delta.histogram()[12:]) / (crop.width * crop.height)
                changed = f'{pct:.3f}'
                state = 'motion' if pct >= 1 else 'check_static'
            if crop.getextrema()[1] < 12:
                state = 'black'
            previous = crop
            row = [name, f'{(now-shown)/1000:.3f}', channel(pic) or '', state, changed]
            writer.writerow(row)
            out.flush()
            print(*row, flush=True)
    # The first video sample normally precedes the screen commit by one frame.
    anchor = next((t for line, t in records.items()
                   if (event := EVENT.search(line)) and int(event[1]) == shown), None)
    if anchor is None:
        raise RuntimeError('No matching shown in the cold-start PID log')
    rows = []
    for line, epoch in records.items():
        t = epoch - anchor
        if t < start - shown - 10:
            continue
        if event := EVENT.search(line):
            rows.append([t, 'shown', int(event[2]), event[3].decode(), '', '', '', '', ''])
        elif video := VIDEO.search(line):
            offset, buffer, age = map(int, video.groups()[1:])
            pace = PACE.search(line)
            rows.append([t, 'video', station, 'native', video[1].decode(),
                         offset if offset != -9223372036854775807 else '', buffer, age, '', '', '',
                         float(pace[1]) if pace else ''])
        elif gap := GAP.search(line):
            rows.append([t, 'gap', station, 'native', '', '', '', '', int(gap[1])])
        elif BUFFERING.search(line):
            rows.append([t, 'buffering', station, 'native', '', '', '', '', '', ''])
        elif resumed := RESUMED.search(line):
            rows.append([t, 'resumed', station, 'native', '', '', '', '', '', int(resumed[1])])
        elif repeat := REPEAT.search(line):
            rows.append([t, 'duplicate', station, 'native', '', '', '', '', '', '', int(repeat[1])])
        elif extra := EXTRA.search(line):
            rows.append([t, 'additional', station, 'native', '', '', '', '', '', '', int(extra[1])])
        elif recovered := RECOVERY.search(line):
            rows.append([t, 'recovered', station, 'native', '', '', '', '', '', '', int(recovered[1])])
    with (dest / 'live.tsv').open('w', encoding='utf-8', newline='') as out:
        writer = csv.writer(out, delimiter='\t')
        writer.writerow(['since_shown_ms', 'event', 'channel', 'player', 'resolution',
                         'offset_ms', 'buffer_ms', 'last_frame_ms', 'gap_ms', 'rebuffer_ms',
                         'retry_wait_or_recovery_ms', 'speed_target'])
        writer.writerows(r + [''] * (12-len(r)) for r in rows)
    return rows


def summarize(rows):
    samples = [r for r in rows if r[1] == 'video']
    steady = [r[5] for r in samples if r[0] >= 20000 and r[5] != '']
    gaps = [r[8] for r in rows if r[1] == 'gap']
    stats = {
        'shown_events': sum(r[1] == 'shown' for r in rows),
        'web_fallback': any(r[3] == 'web' for r in rows),
        'video_samples': len(samples),
        'resolutions': ','.join(sorted({r[4] for r in samples})),
        'first_offset_ms': samples[0][5] if samples else '',
        'steady_samples_at_20s_or_later': len(steady),
        'steady_offset_median_ms': median(steady) if steady else '',
        'buffer_min_ms': min((r[6] for r in samples), default=''),
        'buffer_median_ms': median(r[6] for r in samples) if samples else '',
        'frame_age_median_ms': median(r[7] for r in samples) if samples else '',
        'frame_age_max_ms': max((r[7] for r in samples), default=''),
        'reported_gaps': len(gaps),
        'longest_reported_gap_ms': max(gaps, default=0),
    }
    return stats


def run(label, seconds, capture_frames=True):
    if ADB[1:] != ['-P', '5049', '-s', 'emulator-5578'] or adb(
            'shell', 'getprop', 'ro.kernel.qemu').strip() != b'1':
        raise RuntimeError('Expected the dedicated TV emulator on port 5049')
    version = re.search(rb'\bversionName=(\S+)', adb('shell', 'dumpsys', 'package', PACKAGE))
    if not version:
        raise RuntimeError('Install the APK first')
    dest = ROOT / 'build' / 'quality' / label
    dest.mkdir(parents=True, exist_ok=False)
    old = adb('shell', 'getprop', PROP).strip().decode()
    print('Version', version[1].decode(), 'output', dest, flush=True)
    try:
        adb('shell', 'setprop', PROP, 'D')
        adb('shell', 'am', 'force-stop', PACKAGE)
        start, _ = timed_shell(f'am start -W -n {PACKAGE}/.TvActivity')
        pid = int(adb('shell', 'pidof', PACKAGE).strip())
        shown, seen, player = wait_shown(start, 1, 30)
        if shown is None:
            (dest / 'startup-failed.png').write_bytes(capture()[1])
            raise RuntimeError(f'Expected channel 01 in 30s, saw {seen}')
        print('Shown', player, shown-start, 'ms, PID', pid, flush=True)
        rows = measure(dest, start, shown, seconds, pid, capture_frames)
        stats = dict(version=version[1].decode(), pid=pid, requested_seconds=seconds, screenshots=capture_frames,
                     startup_ms=shown-start, **summarize(rows))
        if tuple(map(int, version[1].split(b'-')[0].split(b'.')[:2])) >= (1, 13):
            stats.update(duplicates=sum(row[1] == 'duplicate' for row in rows),
                         additional=sum(row[1] == 'additional' for row in rows),
                         recovered=sum(row[1] == 'recovered' for row in rows),
                         rebuffer_count=sum(row[1] == 'buffering' for row in rows),
                         resumed_count=sum(row[1] == 'resumed' for row in rows),
                         resumed_buffering_ms=sum(row[9] for row in rows if row[1] == 'resumed'))
        summary = ''.join(f'{key}\t{value}\n' for key, value in stats.items())
        (dest / 'summary.tsv').write_text(summary, encoding='utf-8')
        print(summary, flush=True)
        if not stats['video_samples'] or stats['web_fallback']:
            raise RuntimeError('Native session unavailable or fell back to the web player')
        if max(r[0] for r in rows if r[1] == 'video') < seconds * 1000 - 6000:
            raise RuntimeError('Video telemetry ended early. Inspect live.tsv and screenshots')
    finally:
        try:
            adb('shell', 'am', 'force-stop', PACKAGE)
        finally:
            adb('shell', 'setprop ' + PROP + ' ' + shlex.quote(old))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    parser.add_argument('--seconds', type=int, default=55)
    parser.add_argument('--no-capture', action='store_true', help='Sample playback logs without taking screenshots')
    args = parser.parse_args()
    if not re.fullmatch(r'[A-Za-z0-9_-]+', args.label):
        parser.error('Use letters, digits, hyphens and underscores only')
    if args.seconds < 1:
        parser.error('Duration must be positive')
    run(args.label, args.seconds, not args.no_capture)
