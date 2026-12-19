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

        // When the last segment is already old, keep enough of it for a
        // late refresh. A fresh window with ample headroom stays unchanged.
        long late = LiveEdge.advance(NOW, NOW - DURATION - 13500, DURATION, DURATION - 10000);
        if (late <= 0 || late > 2500) throw new AssertionError("Too little reserve for a late refresh");
        unchanged(NOW, NOW - DURATION - 13500, DURATION, DURATION - 7400);
        unchanged(NOW, NOW - DURATION - 6000, DURATION, DURATION - 10000);

        // An ordinary ten-segment playlist with two segments left should benefit.
        if (LiveEdge.advance(NOW, START, DURATION, POSITION) <= 0)
            throw new AssertionError("No improvement on a fresh CCTV-1 playlist");

        // Sweep every millisecond around the reserve and cap without specifying
        // the exact tuning rule for each playlist age.
        // A published ten-second tail can support a shorter first reload.
        long aligned = LiveEdge.refresh(NOW,START,DURATION,10000);
        if (aligned!=8500 || LiveEdge.start(NOW,START,DURATION,DURATION-10000,10000,aligned)!=0 ||
                LiveEdge.start(NOW,NOW-DURATION-10200,DURATION,DURATION-10000,10000,6300)!=1100)
            throw new AssertionError("First reload not aligned with the timestamp");
        if (LiveEdge.start(NOW,START,DURATION,DURATION-10000,10000,10000)!=0 ||
                LiveEdge.refresh(NOW,START,DURATION,7000)!=0 ||
                LiveEdge.refresh(NOW,0,DURATION,10000)!=0 ||
                LiveEdge.refresh(NOW,NOW-DURATION-19001,DURATION,10000)!=0)
            throw new AssertionError("Unexpected early refresh");
        long fresh = LiveEdge.start(NOW,NOW-DURATION-5400,DURATION,POSITION,10000,10000);
        if (fresh <= 0 || 20000-fresh < 10600)
            throw new AssertionError("Not enough time to fetch the next segment");
        for (long age = -1;age<=20000;age++) {
            long begin = NOW-DURATION-age;
            for (long segment : new long[]{9000,10000,11000}) {
                long refresh = LiveEdge.refresh(NOW,begin,DURATION,segment);
                if (refresh==0) continue;
                long move = LiveEdge.start(NOW,begin,DURATION,DURATION-segment,segment,refresh);
                if (refresh<3500 || refresh>9500 || age<7000 || age>19000 || move<0 ||
                        (age>15000 && segment-move<4600) ||
                        (move>0 && (segment-move<refresh+1500 || age+segment-move<19000)))
                    throw new AssertionError("Unsafe first reload for age="+age+" segment="+segment);
            }
        }
        for (long age=-1;age<=16000;age++) {
            long follow = LiveEdge.followUp(NOW,NOW-DURATION-age,DURATION,10000,false);
            if (age>=4000 && age<6350) {
                if (follow<=10000 || follow>11400 || age+follow>16600)
                    throw new AssertionError("Bad follow-up reload interval");
            } else if (age>=7600 && age<=15000) {
                if (follow<5500 || follow>9000 || age+follow<16600)
                    throw new AssertionError("Unsafe late synchronization");
            } else if (follow!=0) throw new AssertionError("Unexpected steady-state correction");
        }
        if (LiveEdge.followUp(NOW,NOW-DURATION-5770,DURATION,10000,false)!=10830 ||
            LiveEdge.followUp(NOW,NOW-DURATION-5880,DURATION,11000,false)!=10720 ||
            LiveEdge.followUp(NOW,NOW-DURATION-5880,DURATION,6000,false)!=0)
            throw new AssertionError("Regression around variable segment length");
        long delayed = NOW-DURATION-18017;
        if (LiveEdge.refresh(NOW,delayed,DURATION,10000)!=3500 ||
            LiveEdge.start(NOW,delayed,DURATION,DURATION-10000,10000,3500)!=4000 ||
            LiveEdge.start(NOW,delayed,DURATION,DURATION-10000,10000,10000)!=0)
            throw new AssertionError("Late publication should retain six seconds after advance");
        if (LiveEdge.followUp(NOW,NOW-DURATION-6800,DURATION,10000,true)!=11000 ||
                LiveEdge.followUp(NOW,NOW-DURATION-10700,DURATION,10000,true)!=7100 ||
                LiveEdge.followUp(NOW,NOW-DURATION-7800,DURATION,10000,true)!=0)
            throw new AssertionError("Unexpected refresh after late publication");
        if (LiveEdge.retryDelay(16578,42,41)!=1522 || LiveEdge.retryDelay(16578,42,42)!=0 ||
                LiveEdge.retryDelay(20501,43,42)!=0 || LiveEdge.retryDelay(14499,43,42)!=0 ||
                LiveEdge.retryDelay(19500,43,42)!=350 || LiveEdge.retryDelay(14500,43,42)!=1650)
            throw new AssertionError("Late snapshot retry bounds");
        if (LiveEdge.lastChance(18170,1610)!=940 || LiveEdge.lastChance(19000,1300)!=0 ||
                LiveEdge.lastChance(16999,700)!=0 || LiveEdge.lastChance(18200,2300)!=0)
            throw new AssertionError("Last chance budget");
        for (int age=14500;age<=20500;age++) {
            long first=LiveEdge.retryDelay(age,42,41);
            for (long network:new long[]{10,50,120,400,690}) {
                long used = first+network;
                long last = LiveEdge.lastChance(age+used,used);
                if (last<0 || last>950 || used+last>2550)
                    throw new AssertionError("Combined retry budget");
            }
        }
        int checked = 0;
        for (long duration : new long[]{30_000, 61_123, DURATION, 180_000}) {
            for (long age : new long[]{-1, 0, 1, 4_000, 8_000, 12_000, 15_000, 15_001, 60_000}) {
                for (long left = 0; left <= 25_000; left++) {
                    long advance = LiveEdge.advance(NOW, NOW - duration - age, duration, duration - left);
                    if (advance < 0 || advance > 8_500 || (advance > 0 &&
                            (left - advance < 7_500 || age < 0 || age >= 60_000))) {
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
