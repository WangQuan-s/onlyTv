"""Offline regressions for stats_clock.py. Run python tests/test_stats_clock.py."""
import unittest
from stats_clock import analyze, program_end


class ClockTest(unittest.TestCase):
    def setUp(self):
        # The status is collected 10 ms before the screenshot midpoint.
        now = 1797227200
        self.rows = [dict(ts=now + i / 2 + .01, ms=20, ready=4, pos=i / 2,
                          edge=12 + (i // 8) * 4) for i in range(60)]
        self.clocks = [dict(ts=now + i - .25, server=now + i,
                            parts=[dict(clock=now + i - 12, duration=4)])
                       for i in range(0, 30, 4)]

    def test_alignment_and_jump(self):
        for r in self.rows[32:]:
            r['pos'] += 5
        _, delays, s = analyze(self.rows, self.clocks)
        self.assertAlmostEqual(delays[0], 20)
        self.assertAlmostEqual(delays[-1], 15)
        self.assertEqual((s['anchors'], s['jumps'], s['stalls']), (8, 1, 0))

    def test_bad_clock_or_mismatched_edge(self):
        m = self.clocks[0]
        for clock in (None, float('nan'), m['ts'] + 10, m['ts'] - 3600):
            self.assertIsNone(program_end(dict(m, parts=[dict(clock=clock, duration=4)])))
        self.assertIsNone(program_end(dict(m, server=m['ts'] - 60)))
        for clocks in ([], self.clocks[:2], self.clocks[:1] * 20,
                       [dict(m, ts=m['ts'] - 3) for m in self.clocks]):
            self.assertEqual(analyze(self.rows, clocks)[1], [None] * len(self.rows))
        competing = [dict(m, parts=[dict(clock=m['ts'] - 20, duration=4)])
                     for m in self.clocks]
        self.assertEqual(analyze(self.rows, self.clocks + competing)[1], [None] * len(self.rows))
        for r in self.rows:
            r['edge'] = 999
        self.assertEqual(analyze(self.rows, self.clocks)[1], [None] * len(self.rows))

    def test_stall_gap_reset(self):
        self.rows[20].update(pos=9.5, ready=2)
        self.rows[21].update(pos=9.5, ready=2)
        for r in self.rows[22:]:
            r['pos'] -= 1
        self.rows[-2].update(pos=0, edge=4)
        self.rows[-1].update(pos=.5, edge=4)
        del self.rows[32:36]
        _, delays, s = analyze(self.rows, self.clocks)
        self.assertEqual((s['stalls'], s['stalled_seconds'], s['not_ready']), (1, 1, 2))
        self.assertEqual((s['resets'], s['gaps']), (1, 1))
        self.assertAlmostEqual(delays[22], 21)
        self.assertIsNone(delays[20])
        self.assertIsNone(delays[-1])


if __name__ == '__main__':
    unittest.main()
