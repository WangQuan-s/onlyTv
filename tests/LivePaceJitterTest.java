package cn.jiankan.livetv;

import java.util.Random;

/** Deterministic delivery model, with no device or wall-clock dependencies. */
public final class LivePaceJitterTest {
    private static int runs;

    // One complete segment every 10 s. Age is the gap from the newest
    // available frame to the live clock at an on-time delivery.
    private static int trial(int age, int jitterMax, int spike, boolean signalLate, int count) {
        int stalls = 0;
        for (int seed=0; seed<count; seed++) {
            runs++;
            Random random = new Random(20261225 + seed);
            LivePace pace = new LivePace();
            double offset = 24000;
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
                float rate = pace.adjust(t,Math.round(offset),Math.max(0,buffer),1f,true,false);
                if (rate > 1.02005f || rate < .98495f || (rate > 1 && buffer < 6000))
                    throw new AssertionError("Invalid speed at "+t+" seed "+seed);
                offset += stalled ? 50 : 50*(1-rate);
            }
        }
        return stalls;
    }

    public static void main(String[] args) {
        int spikes = trial(8000,500,3300,false,100);
        if (spikes != 0) throw new AssertionError("Buffer drained in "+spikes+" spike trials");
        int stalls = 0;
        for (int age : new int[]{6000,6400,6600,6800,7000,7200,7500,8000,8200,9000}) {
            for (int jitter : new int[]{0,500,1000,2000,3500,4000})
                stalls += trial(age,jitter,0,false,30);
            stalls += trial(age,500,3300,false,30);
            stalls += trial(age,4000,0,true,30);
            stalls += trial(age,500,3800,false,30);
        }
        // 1.19 baseline across 2,700 scenarios, including prolonged poor links.
        if (stalls > 171) throw new AssertionError("Increased stall count "+stalls);
        System.out.println(runs+" synthetic sessions, "+spikes+" spike stalls, "+stalls+" grid stalls.");
    }
}
