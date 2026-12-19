"""Offline tests for tools/check_streams.py. No live TV requests."""
import csv
import io
import ssl
import tempfile
import unittest
import uuid
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import MagicMock, patch

from tv_channels import command
import check_streams as probe


PLAYLIST = b"""#EXTM3U
#EXT-X-MEDIA-SEQUENCE:25
#EXT-X-PROGRAM-DATE-TIME:2026-12-20T00:00:00+08:00
#EXTINF:10,
first.ts
#EXTINF:9.5,
next.ts?token=private
"""
MEDIA = (b'G'+bytes(187))*8
ITEM = next(probe.channels())


class StreamTests(unittest.TestCase):
    def test_retired_station_and_remote_steps(self):
        entries = dict(probe.station_rows())
        numbers = tuple(entries)
        self.assertEqual(numbers, (*range(1, 16), *range(17, 55)))
        self.assertEqual([entries[n][0] for n in (15,17,18,21,49,54)],
                         ['央视十五套','央视十七套','央视5+','湖南卫视','湖南电影','金鹰卡通'])
        for previous, target in ((15,17), (54,1)):
            self.assertEqual(command(previous,target,numbers), 'input keyevent KEYCODE_DPAD_DOWN')
            self.assertEqual(command(target,previous,numbers), 'input keyevent KEYCODE_DPAD_UP')
        self.assertEqual(command(15,54,numbers), 'input keyevent KEYCODE_5 KEYCODE_4')
        with self.assertRaises(ValueError):
            command(15,16,numbers)

    def test_wrong_skip_marker_rejected(self):
        with patch.object(Path, 'read_text', return_value='[skip=16]\n'):
            with self.assertRaisesRegex(ValueError, 'entry at number 1'):
                list(probe.station_rows())

    def test_bundled_inputs(self):
        stations = list(probe.channels())
        self.assertEqual(len(stations), 46)
        self.assertEqual(len({item[2] for item in stations}), len(stations))
        self.assertTrue(all(probe.SOURCE.fullmatch('https://'+probe.HOST+path)
                            for _, _, path in stations))
        self.assertNotIn(16, {item[0] for item in stations})
        self.assertTrue(probe.TLS.check_hostname)
        self.assertEqual(probe.TLS.verify_mode, ssl.CERT_REQUIRED)

    def test_sequence_clock_and_fractional_duration(self):
        seq, end, duration, tail = probe.parse_playlist(PLAYLIST)
        self.assertEqual((seq, duration, tail), (26, 9.5, 'next.ts?token=private'))
        self.assertEqual(probe.datetime.fromtimestamp(end, probe.timezone.utc).isoformat(),
                         '2026-12-19T16:00:19.500000+00:00')

    def test_unsupported_and_unusable(self):
        for source in [b'<html>', b'#EXTM3U', b'x'*65537, PLAYLIST+b'#EXT-X-ENDLIST',
                       PLAYLIST.replace(b'+08:00', b''), PLAYLIST.replace(b'9.5', b'-1'),
                       PLAYLIST.replace(b'next.ts', b'#EXT-X-GAP\nnext.ts'),
                       PLAYLIST.replace(b'next.ts', b'https://example.invalid/next.ts'),
                       PLAYLIST.replace(b'next.ts', b'../other.ts')]:
            with self.assertRaises(probe.Invalid):
                probe.parse_playlist(source)
        for broken in [b'<html>', b'G'*188, bytes(1504), MEDIA[:188]+b'X'+MEDIA[189:]]:
            with self.assertRaisesRegex(probe.Invalid, 'not_ts'):
                probe.check_ts(broken)
        probe.check_ts(MEDIA)

    def test_limited_read_and_no_redirect(self):
        connection = MagicMock()
        response = connection.getresponse.return_value.__enter__.return_value
        response.status = 200
        probe.get(connection, '/a.ts', True)
        response.read.assert_called_once_with(1504)
        connection.request.assert_called_once_with('GET', '/a.ts', headers={'Range':'bytes=0-1503'})
        response.status = 302
        with self.assertRaisesRegex(probe.Invalid, 'http_302'):
            probe.get(connection, '/one.m3u8')
        self.assertEqual(connection.request.call_count, 2)

    def test_sample_boundaries_and_redaction(self):
        end = probe.parse_playlist(PLAYLIST)[1]
        for age, expected in [(-4, 'future'), (10, 'ok'), (31, 'stale')]:
            with patch.object(probe, 'get', side_effect=[PLAYLIST, MEDIA]), \
                    patch.object(probe.time, 'time', return_value=end+age):
                row = probe.sample(ITEM, True)
            self.assertEqual((row['playlist'], row['media']), (expected, 'ok'))
            self.assertNotIn('private', str(row))
        with patch.object(probe, 'get', side_effect=[PLAYLIST, TimeoutError('token=private')]):
            row = probe.sample(ITEM, True)
        self.assertNotIn('private', str(row))
        self.assertEqual(row['media'], 'timeout')
        self.assertFalse(probe.healthy(row))

    def test_requires_both_sequence_and_programme_clock(self):
        a = dict(seq=1, duration_s=10, tail_utc='2026-12-20T00:00:00Z',
                 observed='2026-12-20T00:00:05Z')
        b = dict(a, observed='2026-12-20T00:00:08Z')
        self.assertEqual(probe.progress(a, b), '-')
        b.update(observed='2026-12-20T00:00:30Z')
        self.assertEqual(probe.progress(a, b), 'sequence_not_advanced')
        b.update(seq=3)
        self.assertEqual(probe.progress(a, b), 'timestamp_not_advanced')
        b.update(tail_utc='2026-12-20T00:00:20Z')
        self.assertEqual(probe.progress(a, b), 'ok')

    def test_timing_skips_repeats_and_separate_runs(self):
        rows = [dict(run=run, channel='01', seq=str(sequence), duration_s=10, age_s=6,
                     playlist_ms=23, observed=f'2026-12-20T00:00:{stamp:02}Z')
                for run, stamp, sequence in [(1, 0, 7), (1, 3, 7), (1, 6, 8), (1, 15, 9), (2, 24, 10)]]
        changes = list(probe.timing(rows))
        self.assertEqual([r[4] for r in changes], ['', 9])

    def test_sparse_coverage_and_consecutive_failures(self):
        base = dict(progress='-', media='-', playlist='ok')
        rows = [dict(base, observed='2026-12-'+t+':00+08:00') for t in (
            '17T17:59', '17T18:00', '17T22:59', '17T23:00', '19T23:00')]
        rows[1]['media'] = 'not_ts'
        rows[2]['progress'] = 'sequence_not_advanced'
        rows[4]['playlist'] = 'timeout'
        self.assertEqual(probe.coverage(rows[:1]), [1, 0, '', 0, 0, '无'])
        self.assertEqual(probe.coverage(rows), [2, 1, 48*3600, 2, 2, rows[-1]['observed']])

    def test_append_retains_failed_attempts(self):
        tmp = Path(tempfile.gettempdir())/('onlyTv-probe-'+uuid.uuid4().hex)
        with patch.object(probe, 'ROOT', tmp), \
                patch.object(probe, 'channels', return_value=[ITEM]), redirect_stdout(io.StringIO()):
            folder = tmp/'build'/'quality'/'sample'
            for directory in (tmp, tmp/'build', tmp/'build'/'quality', folder):
                directory.mkdir()
                self.addCleanup(directory.rmdir)
            for filename in ('observations.tsv', 'channels.tsv'):
                self.addCleanup((folder/filename).unlink, missing_ok=True)
            end = probe.parse_playlist(PLAYLIST)[1]
            with patch.object(probe, 'get', side_effect=[PLAYLIST, MEDIA]), \
                    patch.object(probe.time, 'time', return_value=end+5):
                probe.run('sample', 1, 60)
            with patch.object(probe, 'get', side_effect=TimeoutError()):
                probe.run('sample', 1, 60)
            with (folder/'channels.tsv').open(encoding='utf-8-sig') as data:
                rows = list(csv.reader(data, delimiter='\t'))
            self.assertEqual(rows[1][5:8], ['2','1','50.00%'])
            summary = dict(zip(rows[0], rows[1], strict=True))
            self.assertIn('timeout', summary['失败原因'])
            self.assertEqual(summary['最多连续失败次数'], '1')
            self.assertEqual(summary['最后失败时间'], summary['末次采样'])
            self.assertNotIn('private', (folder/'observations.tsv').read_text(encoding='utf-8-sig'))


if __name__ == '__main__':
    unittest.main()
