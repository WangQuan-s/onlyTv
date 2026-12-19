package cn.jiankan.livetv;

/** Offline checks for the proposed advance of Media3's default position, in ms. */
public final class LiveEdgeTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long DURATION = 100_000;
    private static final long START = NOW - DURATION - 8_000;
    private static final long POSITION = DURATION - 20_000;

    private static void unchanged(long now, long start, long duration, long position) {
        long delta = LiveEdge.advance(now, start, duration, position);
        if (delta != 0) {
            throw new AssertionError("Unexpected advance of " + delta + " for now=" + now
                + " start=" + start + " duration=" + duration + " position=" + position);
        }
    }

    public static void main(String[] args) {
        // Cover both Media3 sentinel values and unknown or corrupt input.
        for (long bad : new long[]{Long.MIN_VALUE, Long.MIN_VALUE + 1, -1, Long.MAX_VALUE}) {
            unchanged(bad, START, DURATION, POSITION);
            unchanged(NOW, bad, DURATION, POSITION);
            unchanged(NOW, START, bad, POSITION);
            unchanged(NOW, START, DURATION, bad);
        }
        unchanged(0, START, DURATION, POSITION);
        unchanged(DURATION + 8_000, 0, DURATION, POSITION);
        unchanged(NOW, NOW + 1, DURATION, POSITION);
        unchanged(NOW, NOW - DURATION + 1, DURATION, POSITION);
        unchanged(NOW, NOW - DURATION - 60_000, DURATION, POSITION);
        unchanged(NOW, START, DURATION, DURATION);
        unchanged(NOW, START, DURATION, DURATION + 1);
        unchanged(NOW, START, DURATION, 0);
        unchanged(NOW, NOW - 28_000, 20_000, 1_000);
        unchanged(NOW, NOW - 308_000, 300_000, 280_000);
        unchanged(NOW, START, DURATION, DURATION - 5_000);

        // An ordinary ten-segment playlist with two segments left should benefit.
        if (LiveEdge.advance(NOW, START, DURATION, POSITION) <= 0)
            throw new AssertionError("No improvement on a fresh CCTV-1 playlist");

        // Sweep every millisecond around the reserve and cap without specifying
        // the exact tuning rule for each playlist age.
        int checked = 0;
        for (long duration : new long[]{30_000, 61_123, DURATION, 180_000}) {
            for (long age : new long[]{-1, 0, 1, 4_000, 8_000, 12_000, 15_000, 15_001, 60_000}) {
                for (long left = 0; left <= 25_000; left++) {
                    long advance = LiveEdge.advance(NOW, NOW - duration - age, duration, duration - left);
                    if (advance < 0 || advance > 8_500 || (advance > 0 &&
                            (left - advance < 6_000 || age < 0 || age >= 60_000))) {
                        throw new AssertionError("Unsafe advance=" + advance + " duration=" + duration
                            + " age=" + age + " remaining=" + left);
                    }
                    checked++;
                }
            }
        }
        System.out.println("Passed live edge checks for invalid inputs and " + checked + " windows.");
    }
}
