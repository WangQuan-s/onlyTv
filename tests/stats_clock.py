"""Estimate live delay from cctv1_compare captures, offline and without images.

    python tests/stats_clock.py clocklive-b ysp cctv

PDT labels the broadcaster's stream timeline. This is an estimate relative to
that clock, not a measurement from a studio camera. No PDT => no delay estimate.
"""
import argparse
import json
import math
import re
from collections import Counter
from pathlib import Path
from statistics import median


def number(value):
    return type(value) in (int, float) and math.isfinite(value)


def load(path):
    if not path.is_file():
        return []
    rows = []
    with path.open(encoding='utf-8') as f:
        for line in f:
            if not line.strip():
                continue
            row = json.loads(line)
            if not isinstance(row, dict) or not number(row.get('ts')):
                raise ValueError(f'{path.name} has an invalid sample time')
            rows.append(row)
    return rows


def program_end(m):
    """Only use coherent live windows. A missing tag is not time zero."""
    parts = m.get('parts')
    if not isinstance(parts, list) or not parts:
        return None
    server = m.get('server')
    if server is not None and (not number(server) or abs(server - m['ts']) > 5):
        return None
    end = None
    for part in parts:
        if not isinstance(part, dict):
            return None
        clock, length = part.get('clock'), part.get('duration')
        if not number(clock) or not number(length) or not 0 < length <= 60:
            return None
        # Some playlists round each start to whole seconds.
        if end is not None and abs(clock - end) > 1.05:
            return None
        end = clock + length
    if -2 <= m['ts'] - end <= 60:
        return end
    return None


def presentation_time(row):
    # Playback status was sampled before the screenshot, whose midpoint is ts.
    ms = row.get('ms')
    return row['ts'] - ms / 2000 if number(ms) and ms >= 0 else row['ts']


def playable(r):
    return (number(r.get('pos')) and r['pos'] >= 0 and
            number(r.get('ready')) and r['ready'] >= 3)


def match_clock(rows, clocks):
    """Align observed seekable edge changes with independent playlist updates."""
    updates = []
    for m in sorted(clocks, key=lambda x: x['ts']):
        end = program_end(m)
        if end is not None and rows[0]['ts']-3 <= m['ts'] <= rows[-1]['ts']:
            updates.append((m['ts'], end))

    anchors = []
    i, prev, last_end = 0, None, -math.inf
    for r in rows:
        edge, ts = r.get('edge'), presentation_time(r)
        if not number(edge) or edge <= 0:
            continue
        if prev is not None and edge < prev + .25:
            continue
        prev = edge
        candidates = []
        while i < len(updates) and updates[i][0] <= ts:
            when, end = updates[i]
            if ts - when <= 2.5 and end > last_end + .1:
                candidates.append(end)
            i += 1
        # A playlist response can precede the player's update by a few samples.
        # Skip competing timelines and never reuse an unchanged video edge.
        if candidates and max(candidates) - min(candidates) <= 1:
            last_end = candidates[-1]
            anchors.append((ts, last_end - edge))

    if len(anchors) < 3:
        return [], len(anchors)
    origin = median(x for _, x in anchors)
    good = [(t, x) for t, x in anchors if abs(x - origin) <= 1]
    if len(good) < 3 or len(good)*3 < len(anchors)*2 or good[-1][0]-good[0][0] < 5:
        return [], len(anchors)
    return good, len(anchors)


def analyze(rows, clocks):
    """Return per-frame delay and observed playback problems, ignoring capture gaps."""
    times = [presentation_time(r) for r in rows]
    if any(t <= s for s, t in zip(times, times[1:])):
        raise ValueError('non-monotonic samples, verify the run directory was not reused')

    stats = Counter()
    stops, frozen, epochs = [], 0., [0]
    for i, (a, b) in enumerate(zip(rows, rows[1:]), 1):
        dt = times[i] - times[i-1]
        delta = b['pos']-a['pos'] if number(a.get('pos')) and number(b.get('pos')) else None
        rewind = delta is not None and delta < -.35
        reset = number(a.get('edge')) and number(b.get('edge')) and b['edge'] < a['edge'] - .5
        if rewind or reset:
            stats['resets'] += 1
            epochs.append(i)
        if dt > 1.5 or delta is None:
            stats['gaps'] += 1
        elif not (rewind or reset):
            if delta > dt*1.5 + .5:
                stats['jumps'] += 1
            if abs(delta) <= dt*.2:
                frozen += dt
                continue
        if frozen >= .9:
            stops.append(frozen)
        frozen = 0.
    if frozen >= .9:
        stops.append(frozen)

    # Never carry an offset through a playback reset. Only extrapolate near
    # measured anchors and ignore frames that were buffering or unavailable.
    delays = [None]*len(rows)
    epochs.append(len(rows))
    for start, stop in zip(epochs, epochs[1:]):
        good, total = match_clock(rows[start:stop], clocks)
        stats['anchors'] += len(good)
        stats['candidates'] += total
        if not good:
            continue
        origin = median(x for _, x in good)
        for i in range(start, stop):
            if not playable(rows[i]) or not any(abs(times[i]-t) <= 18 for t, _ in good):
                continue
            delay = times[i] - origin - rows[i]['pos']
            if 0 <= delay <= 120:
                delays[i] = delay
    stats['stalls'] = len(stops)
    stats['stalled_seconds'] = sum(stops)
    stats['not_ready'] = sum(not playable(r) for r in rows)
    return [t-times[0] for t in times], delays, stats


def report(root, name, settled):
    rows = load(root / (name + '.jsonl'))
    if not rows:
        print(name, 'no playback samples')
        return
    starts = {r['startSec'] for r in rows if number(r.get('startSec'))}
    if len(starts) > 1 or (starts and min(starts) < 0):
        raise ValueError('inconsistent startup times, verify the run directory was not reused')
    start = f'start {min(starts):.2f}s, ' if starts else ''
    clocks = load(root / (name + '-clock.jsonl'))
    elapsed, delays, s = analyze(rows, clocks)
    quality = Counter((r['width'], r.get('height') or '?') for r in rows
                      if playable(r) and r.get('width'))
    sizes = ', '.join(f'{w}x{h} ({n})' for (w, h), n in quality.most_common())
    print(f"{name}: {start}{elapsed[-1]:.1f}s after playback, {len(rows)} samples, {sizes or 'size unknown'}")
    print(f"  stalls >=0.9s: {s['stalls']} (~{s['stalled_seconds']:.1f}s), "
          f"not ready: {s['not_ready']} samples, jumps: {s['jumps']}, "
          f"resets: {s['resets']}, capture gaps: {s['gaps']}")
    print(f"  PDT anchors: {s['anchors']}/{s['candidates']} from {len(clocks)} playlists")
    if not any(x is not None for x in delays):
        print('  delay unavailable: missing or inconsistent program timeline')
        return
    for label, lo, hi in [('first 10s', 0, 10), (f'after {settled:g}s', settled, math.inf),
                          ('last 10s', max(0, elapsed[-1]-10), math.inf)]:
        window = [x for t, x in zip(elapsed, delays) if lo <= t < hi]
        samples = sorted(x for x in window if x is not None)
        if len(samples) >= 3:
            p90 = samples[math.ceil(.9*len(samples))-1]
            print(f'  {label}: median {median(samples):.2f}s, p90 {p90:.2f}s '
                  f'({len(samples)}/{len(window)} sampled)')
        else:
            print(f'  {label}: insufficient samples')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('run', help='capture folder name under build/delay')
    parser.add_argument('streams', nargs='*', help='e.g. ysp old-ysp cctv')
    parser.add_argument('--settled', type=float, default=20, help='seconds after playback')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1] / 'build' / 'delay' / args.run
    if not re.fullmatch('[a-zA-Z0-9_-]+', args.run) or not root.is_dir():
        parser.error('unknown run')
    if not math.isfinite(args.settled) or args.settled < 0:
        parser.error('invalid elapsed time')
    streams = args.streams or [p.stem for p in sorted(root.glob('*.jsonl'))
                               if not p.stem.endswith('-clock')]
    if not streams:
        parser.error('no samples')
    for name in streams:
        if not re.fullmatch('[a-zA-Z0-9_-]+', name):
            parser.error('invalid stream name')
        try:
            report(root, name, args.settled)
        except (ValueError, OSError) as e:
            parser.error(f'{name}: {e}')
