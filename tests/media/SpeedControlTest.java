package cn.jiankan.livetv;

import android.os.SystemClock;
import androidx.media3.common.MediaItem;
import java.util.Random;

/** Real Media3 speed controller, simulated clock, delivery and playback.
 * Run with --csv to compare identical trajectories across player revisions. */
public final class SpeedControlTest {
    private static final int LENGTH = 360000, TRIALS = 200;
    private static final MediaItem.LiveConfiguration CONFIG = new MediaItem.LiveConfiguration.Builder()
        .setTargetOffsetMs(18100).setMinPlaybackSpeed(.985f).setMaxPlaybackSpeed(1.03f).build();

    private int stalls, stalledMs, affected, runs;
    private long endLag;

    private void trialGroup(int initial, int profile, boolean variable, boolean recovery,
                            boolean independent, boolean csv) {
        final int step = variable ? 20 : 50;
        final long baseSeed = variable ? (independent ? 9165927L : 4930231L)+17311L*profile :
            (independent ? 1037273L : 810407L);
        for (int seed=0; seed<TRIALS; seed++) {
            Random random = new Random(baseSeed + 37L*seed);
            int age = recovery ? 5200+random.nextInt(1901) : 5500+random.nextInt(3701);
            int jitter = recovery ? 3000+random.nextInt(1001) : 500+random.nextInt(3501);
            int next = 10000, delay = 0, stops = 0, waiting = 0;
            int published = 0, transfer = profile;
            double offset = initial;
            boolean stalled = false;
            SystemClock.now = 123000;
            GuardedSpeed speed = new GuardedSpeed(false);
            speed.setLiveConfiguration(CONFIG);
            speed.trustClock(true);
            for (int t=0; t<=LENGTH; t+=step) {
                SystemClock.now = 123000+t;
                // Profile zero is instant. For the independent sample set,
                // vary each transfer between 0.2 and 4 s, in 120 ms chunks.
                if (variable && profile!=0 && t>0 && t%10000==0)
                    transfer = 200+random.nextInt(3801);
                int elapsed = t-next-delay;
                if (elapsed>=transfer) {
                    published = next;
                    next += 10000;
                    if (recovery) {
                        // Two minutes of poor delivery, then a stable link.
                        // Half of the runs include a second late segment.
                        delay = next<=120000 ? 1200+random.nextInt(jitter+1) : random.nextInt(351);
                        if (next==280000 && seed%2==0) delay+=3500;
                    } else {
                        delay = random.nextInt(jitter+1);
                        if (next==190000 && seed%3==0) delay+=2500;
                    }
                } else if (elapsed>0) {
                    int received = variable ? elapsed/120*120 : elapsed;
                    published = next-10000+10000*received/transfer;
                }
                long buffer = Math.round(offset)-age-(t-published);
                if (!stalled && buffer<=0) {
                    stalled = true;
                    stops++;
                    speed.notifyRebuffer();
                }
                if (stalled && buffer>=1500) stalled = false;
                if (stalled) {
                    waiting += step;
                    offset += step;
                    continue;
                }
                float rate = speed.getAdjustedPlaybackSpeed(Math.round(offset*1000),buffer*1000);
                if (!(rate>=.985f && rate<=1.03f) || (rate>1 && buffer<3000))
                    throw new AssertionError("Unsafe rate at "+t+" seed "+seed);
                offset += step*(1-rate);
            }
            runs++;
            stalls += stops;
            stalledMs += waiting;
            if (stops>0) affected++;
            endLag += Math.round(offset);
            if (csv) System.out.println(initial+","+profile+","+seed+","+stops+","+waiting+","+Math.round(offset));
        }
    }

    public static void main(String[] args) {
        java.util.List<String> flags = java.util.Arrays.asList(args);
        boolean csv = flags.contains("--csv"), variable = flags.contains("--variable");
        boolean recovery = flags.contains("--recovery"), independent = flags.contains("--independent");
        if (variable && recovery) throw new IllegalArgumentException("Choose one delivery profile");
        SpeedControlTest test = new SpeedControlTest();
        int[] profiles = variable ? new int[]{0,1,2,3} : new int[]{0,600,1800,3200};
        int[] offsets = recovery ? new int[]{21000,21500,23000,24000} : new int[]{21500,24000};
        for (int initial : offsets)
            for (int profile : profiles) test.trialGroup(initial,profile,variable,recovery,independent,csv);
        if (csv) return;
        long mean = Math.round((double)test.endLag/test.runs);
        String scenario = recovery ? "recovery" : variable ? "variable" : "fixed";
        System.out.println("Media3 "+scenario+(independent?" B":" A")+" transfers: "+test.affected+
            "/"+test.runs+" affected, "+test.stalls+" stalls, "+test.stalledMs+
            "ms waiting, mean end offset "+mean+"ms");
        // Bound waiting and latency together. Simply drifting away from
        // live or taking longer to recover must not pass on stall count.
        if (flags.contains("--report")) return;
        if (recovery) {
            if (test.stalls>355 || test.affected>295 || test.stalledMs>190000 || mean>21450)
                throw new AssertionError("Recovery stability or latency regression");
        } else if (test.stalls>165 || test.affected>125 || test.stalledMs>110000 || mean>22600) {
            throw new AssertionError("Playback stability or latency regression");
        }
    }
}
