"""Sample onlyTv's bundled HTTPS MPEG-TS live sources, without recording video.

Example: python tools/check_streams.py sources114 --rounds 11 --interval 60
Repeat the command with the same label to append another run. The output
in build/quality/LABEL is cumulative, including unsuccessful requests.
To cover different points in a typical 10-second segment over a day:
python tools/check_streams.py day --rounds 288 --interval 301
For short-interval observations of a single station, without media requests:
python tools/check_streams.py sources114 --timing-channel 1 --rounds 81 --interval 3

Pass means a usable, timestamped media playlist ending between 2 seconds
ahead of the local clock and 30 seconds behind it. Once two segment durations
(at least 15 seconds) have elapsed, both sequence and tail time must advance.
On the first, last and every fifth interval, the newest segment must also
start with MPEG-TS packets. This checks availability, not video decoding.
Use a synchronized local clock and compare samples from different times of day.
"""
import argparse
import csv
import http.client
import re
import ssl
import time
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from statistics import median
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
HOST = 'shangyan-livod-cdn.cmsrict.com'
SOURCE = re.compile(r'https://' + re.escape(HOST) + r'/gitv_live/(G_[A-Z0-9]+(?:-[A-Z0-9]+)*)/\1\.m3u8')
FIELDS = ('run', 'round', 'observed', 'channel', 'name', 'host', 'playlist', 'seq', 'tail_utc',
          'duration_s', 'age_s', 'playlist_ms', 'progress', 'media', 'media_ms')
TLS = ssl.create_default_context()


class Invalid(Exception):
    """Fixed error code only. No URLs or server response content in reports."""


def station_rows():
    """Use the displayed number even if a channel has been retired."""
    number = 0
    for line in (ROOT/'app/assets/channels.tsv').read_text(encoding='utf-8').splitlines():
        if not line.strip() or line in ('[satellite]', '[hunan]'):
            continue
        number += 1
        if line == f'[skip={number}]':
            continue
        if line.startswith('[') or line.count('\t') < 2:
            raise ValueError(f'Invalid channel entry at number {number}')
        yield number, line.split('\t')


def channels():
    for number, row in station_rows():
        name, *_, url = row
        if SOURCE.fullmatch(url):
            yield number, name, urlsplit(url).path
        elif '.m3u8' in url:
            raise ValueError(f'Channel {number} outside the approved direct source list')


def parse_playlist(body):
    if len(body) > 65536:
        raise Invalid('playlist_size')
    lines = body.decode('utf-8-sig').strip().splitlines()
    if not lines or lines[0] != '#EXTM3U' or '#EXT-X-ENDLIST' in lines:
        raise Invalid('not_live')
    seq = end = duration = last = None
    gap = False
    for line in lines:
        if line.startswith('#EXT-X-MEDIA-SEQUENCE:'):
            seq = int(line.split(':', 1)[1]) - 1
        elif line.startswith('#EXT-X-PROGRAM-DATE-TIME:'):
            stamp = datetime.fromisoformat(line.split(':', 1)[1].replace('Z', '+00:00'))
            if stamp.tzinfo is None:
                raise Invalid('missing_timezone')
            end = stamp.timestamp()
        elif line == '#EXT-X-GAP':
            gap = True
        elif line.startswith('#EXTINF:'):
            duration = float(line.split(':', 1)[1].split(',', 1)[0])
        elif line and not line.startswith('#'):
            if seq is None or end is None or duration is None or not 0 < duration <= 60:
                raise Invalid('missing_timing')
            seq += 1
            end += duration
            last = seq, end, duration, line, gap
            gap = False
            duration = None
    if last is None:
        raise Invalid('empty_playlist')
    if last[4]:
        raise Invalid('last_segment_gap')
    if not re.fullmatch(r'[a-zA-Z0-9_-][a-zA-Z0-9_.-]*\.ts(?:\?[^\s#]*)?', last[3]):
        raise Invalid('unsupported_segment')
    return last[:4]


def get(connection, path, media=False):
    # Do not follow redirections or request segments outside the original folder.
    connection.request('GET', path, headers={'Range': 'bytes=0-1503'} if media else {})
    with connection.getresponse() as r:
        if r.status not in ((200, 206) if media else (200,)):
            raise Invalid(f'http_{r.status}')
        return r.read(1504 if media else 65537)


def check_ts(data):
    if len(data) < 188*5 or not all(data[i*188] == 0x47 for i in range(5)):
        raise Invalid('not_ts')


def sample(item, test_media):
    number, name, path = item
    row = dict(channel=f'{number:02}', name=name, host=HOST, media='-', progress='-')
    c = http.client.HTTPSConnection(HOST, timeout=5, context=TLS)
    phase = 'playlist'
    start = time.perf_counter()
    try:
        body = get(c, path)
        seq, end, length, tail = parse_playlist(body)
        age = round(time.time() - end, 3)
        row.update(seq=seq, duration_s=length, age_s=age,
                   tail_utc=datetime.fromtimestamp(end, timezone.utc).isoformat(),
                   playlist='ok' if -2 <= age <= 30 else 'future' if age < -2 else 'stale',
                   playlist_ms=round(1000*(time.perf_counter()-start)))
        if test_media:
            phase = 'media'
            start = time.perf_counter()
            check_ts(get(c, path.rsplit('/', 1)[0]+'/'+tail, media=True))
            row['media'] = 'ok'
    except Invalid as e:
        row[phase] = str(e)
    except ssl.SSLCertVerificationError:
        row[phase] = 'certificate'
    except TimeoutError:
        row[phase] = 'timeout'
    except (ValueError, OSError, OverflowError, http.client.HTTPException) as e:
        row[phase] = type(e).__name__
    finally:
        row[phase+'_ms'] = round(1000*(time.perf_counter()-start))
        row['observed'] = datetime.now().astimezone().isoformat(timespec='milliseconds')
        c.close()
    return row


def progress(previous, row):
    if not previous or 'seq' not in row:
        return '-'
    elapsed = (datetime.fromisoformat(row['observed']) -
               datetime.fromisoformat(previous['observed'])).total_seconds()
    if elapsed < max(15, 2*row['duration_s']):
        return '-'
    if row['seq'] <= previous['seq']:
        return 'sequence_not_advanced'
    if datetime.fromisoformat(row['tail_utc']) <= datetime.fromisoformat(previous['tail_utc']):
        return 'timestamp_not_advanced'
    return 'ok'


def coverage(group):
    """Separate sparse checks from sustained coverage. Use each sample's local time."""
    times = [datetime.fromisoformat(row['observed']) for row in group]
    gaps = [(b-a).total_seconds() for a, b in zip(times, times[1:])]
    days = {t.date() for t in times}
    evening = {t.date() for t in times if 18 <= t.hour < 23}
    failed_days = set()
    longest = consecutive = 0
    last_failure = ''
    for row, t in zip(group, times):
        if healthy(row):
            consecutive = 0
        else:
            failed_days.add(t.date())
            last_failure = row['observed']
            consecutive += 1
            longest = max(longest, consecutive)
    return [len(days), len(evening), round(max(gaps), 3) if gaps else '',
            len(failed_days), longest, last_failure or '无']


def summarize(folder):
    with (folder/'observations.tsv').open(encoding='utf-8-sig') as f:
        groups = defaultdict(list)
        for result in csv.DictReader(f, delimiter='\t'):
            groups[result['channel']].append(result)
    with (folder/'channels.tsv').open('w', encoding='utf-8-sig', newline='') as out:
        write = csv.writer(out, delimiter='\t', lineterminator='\n').writerow
        write(['台号', '频道', '域名', '首次采样', '末次采样', '抽检次数', '通过次数', '通过率',
               '清单正常', '进度正常/可比较', '分段正常/抽检', '清单耗时中位毫秒',
               '末段年龄中位秒', '末段年龄最大秒', '末段年龄超20秒次数', '失败原因',
               '有采样的日期数', '18至23点前有采样的日期数', '最大采样间隔秒',
               '有失败的日期数', '最多连续失败次数', '最后失败时间'])
        for n, group in sorted(groups.items()):
            fresh = sum(r['playlist']=='ok' for r in group)
            passed = sum(healthy(r) for r in group)
            ages = [float(r['age_s']) for r in group if r['age_s']]
            failures = Counter(k+'='+r[k] for r in group for k in ('playlist','progress','media')
                               if r[k] not in ('-', 'ok'))
            counts = [f"{sum(r[k]=='ok' for r in group)}/{sum(r[k]!='-' for r in group)}"
                      for k in ('progress','media')]
            write([n, group[-1]['name'], group[-1]['host'], group[0]['observed'], group[-1]['observed'],
                   len(group), passed, f'{passed/len(group):.2%}', fresh, *counts,
                   median(int(r['playlist_ms']) for r in group), round(median(ages), 3) if ages else '',
                   max(ages, default=''), sum(a>20 for a in ages),
                   '，'.join(f'{k} × {v}' for k,v in sorted(failures.items())) or '无',
                   *coverage(group)])


def healthy(row):
    return row['playlist']=='ok' and all(row[k] in ('-', 'ok') for k in ('progress','media'))


def timing(rows):
    """Summarize adjacent playlist changes. A repeat is normal at 3 s cadence."""
    last = change = None
    for row in rows:
        if not row['seq']:
            last = change = None
            continue
        now = datetime.fromisoformat(row['observed'])
        if last and last['run'] == row['run'] and row['seq'] != last['seq']:
            delta = int(row['seq'])-int(last['seq'])
            spacing = round((now-change).total_seconds(), 3) if change else ''
            yield [row['observed'], row['channel'], row['seq'], delta, spacing,
                   row['duration_s'], last['age_s'], row['age_s'], row['playlist_ms']]
            change = now
        elif not last or last['run'] != row['run']:
            change = None
        last = row


def write_timing(folder):
    with (folder/'observations.tsv').open(encoding='utf-8-sig') as f, \
            (folder/'changes.tsv').open('w', encoding='utf-8-sig', newline='') as out:
        writer = csv.writer(out, delimiter='\t', lineterminator='\n')
        writer.writerow(['首次看到新清单', '台号', '最新序号', '序号变化', '相邻两次更新观测间隔秒',
                         '新末段长度秒', '前次采样旧末段年龄秒', '本次采样新末段年龄秒', '本次清单耗时毫秒'])
        writer.writerows(timing(csv.DictReader(f, delimiter='\t')))


def run(label, rounds, interval, station=None):
    items = list(channels())
    if station is not None:
        items = [item for item in items if item[0]==station]
        if not items:
            raise ValueError('Select a direct channel from channels.tsv')
    folder = ROOT/'build'/'quality'/label
    if station is not None:
        folder = folder/f'timing{station:02}'
    folder.mkdir(parents=True, exist_ok=True)
    path = folder/'observations.tsv'
    if path.exists() and path.stat().st_size:
        with path.open(encoding='utf-8-sig') as f:
            if tuple(next(csv.reader(f, delimiter='\t'))) != FIELDS:
                raise ValueError('Incompatible output format, use another label')
    elif (folder/'channels.tsv').exists() or (folder/'changes.tsv').exists():
        raise ValueError('Summary exists without matching data, use another label')
    run_id = datetime.now().astimezone().isoformat(timespec='seconds')
    previous = {}
    print(run_id, len(items), 'sources at', HOST, flush=True)
    with path.open('a', encoding='utf-8-sig', newline='') as out, ThreadPoolExecutor(3) as pool:
        writer = csv.DictWriter(out, FIELDS, delimiter='\t', lineterminator='\n')
        if out.tell() == 0:
            writer.writeheader()
        for i in range(rounds):
            start = time.monotonic()
            check = station is None and (i==0 or i==rounds-1 or i%5==0)
            result = []
            for row in pool.map(sample, items, [check]*len(items)):
                n = row['channel']
                row.update(run=run_id, round=i+1, progress=progress(previous.get(n),row))
                if 'seq' in row and (n not in previous or station is None or row['progress']!='-'):
                    previous[n] = row
                result.append(row)
                writer.writerow(row)
            out.flush()
            # Keep raw rows durable on every round. For observations spanning
            # days, avoid rereading the entire archive every few seconds.
            if rounds <= 120 or i % max(1, 3600//interval) == 0 or i+1 == rounds:
                summarize(folder)
                if station is not None:
                    write_timing(folder)
            errors = [(r['channel'],r['playlist'],r['progress'],r['media']) for r in result if not healthy(r)]
            if station is None or errors or i%10==0 or i==rounds-1:
                print('round',i+1,'passed',len(result)-len(errors),'media',check,'errors',errors,flush=True)
            if i+1 < rounds:
                time.sleep(max(0, interval - (time.monotonic()-start)))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('label')
    parser.add_argument('--rounds', type=int, default=11)
    parser.add_argument('--interval', type=int, default=60, help='Seconds between starts of rounds')
    parser.add_argument('--timing-channel', type=int, help='Read only one direct playlist, no media')
    args = parser.parse_args()
    minimum = 3 if args.timing_channel is not None else 30
    if not re.fullmatch('[a-zA-Z0-9_-]+', args.label) or args.rounds < 1 or args.interval < minimum:
        parser.error(f'Use a simple label, at least one round and an interval of at least {minimum}s')
    run(args.label, args.rounds, args.interval, args.timing_channel)
