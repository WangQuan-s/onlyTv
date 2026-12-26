package cn.jiankan.livetv;

import java.util.Random;

/** Deterministic delivery model, with no device or wall-clock dependencies. */
public final class LivePaceJitterTest {
    private int runs;
    private final int initial;
    private final float normal;
    private long finalLag;

    private LivePaceJitterTest(int initial,float normal) {
        this.initial=initial;
        this.normal=normal;
    }

    // One complete segment every 10 s. Age is the gap from the newest
    // available frame to the live clock at an on-time delivery.
    private int trial(int age, int jitterMax, int spike, boolean signalLate, int count) {
        int stalls = 0;
        for (int seed=0; seed<count; seed++) {
            runs++;
            Random random = new Random(20261225 + seed);
            LivePace pace = new LivePace();
            double offset = initial;
            int published = 0, next = 10000, jitter = 0;
            boolean stalled = false;
            for (int t=0; t<=360000; t+=50) {
                if (signalLate && t == next && jitter >= 1000) pace.late(t);
                if (t >= next + jitter) {
                    published = next;
                    next += 10000;
                    jitter = random.nextInt(jitterMax + 1);
                    if (next == 250000) jitter += spike;
                }
                long buffer = Math.round(offset) - age - (t - published);
                if (!stalled && buffer <= 0) {
                    stalls++;
                    stalled = true;
                    pace.stall(t);
                }
                if (stalled && buffer >= 1500) stalled = false;
                float rate = pace.adjust(t,Math.round(offset),Math.max(0,buffer),normal,true,false);
                if (rate > Math.max(normal,1.02005f) || rate < .98495f ||
                        (rate > 1 && buffer < 3000) || (rate > normal && buffer < 6000))
                    throw new AssertionError("Invalid speed at "+t+" seed "+seed);
                offset += stalled ? 50 : 50*(1-rate);
            }
            finalLag += Math.round(offset);
        }
        return stalls;
    }

    private void grid(int limit,int spikeLimit) {
        int stalls = 0;
        for (int age : new int[]{6000,6400,6600,6800,7000,7200,7500,8000,8200,9000}) {
            for (int jitter : new int[]{0,500,1000,2000,3500,4000})
                stalls += trial(age,jitter,0,false,30);
            stalls += trial(age,500,3300,false,30);
            stalls += trial(age,4000,0,true,30);
            stalls += trial(age,500,3800,false,30);
        }
        long mean = Math.round((double)finalLag/runs);
        int spikes = trial(8000,500,3300,false,100);
        System.out.println(runs+" synthetic sessions at "+initial+"ms / "+normal+"x, "+
            stalls+" grid stalls, mean end offset "+mean+"ms, "+spikes+" spike stalls.");
        if (stalls > limit || spikes > spikeLimit) throw new AssertionError("Increased stall count");
    }

    public static void main(String[] args) {
        // Run the same grid against older policies with --report to compare
        // outcomes without imposing the new regression thresholds on them.
        boolean report = args.length==1 && "--report".equals(args[0]);
        int any = Integer.MAX_VALUE;
        new LivePaceJitterTest(24000,1f).grid(report?any:0,report?any:0);
        new LivePaceJitterTest(24000,1.008f).grid(report?any:0,report?any:0);
        new LivePaceJitterTest(24000,1.03f).grid(report?any:0,report?any:0);
        new LivePaceJitterTest(21500,1f).grid(report?any:180,report?any:0);
    }
}
