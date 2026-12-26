package cn.jiankan.livetv;

public final class TapCadenceTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static int oldDelay(int gap,boolean queued) {
        int extra = queued ? 0 : Math.min(35,Math.max(0,(200-gap)/2));
        return Math.max(125, Math.min(340, gap+45+extra));
    }

    // Four taps arriving while the first requested channel is still loading.
    // For the remote, the first key is held 30ms, followed by its 55ms guard.
    // Count starts only, with the playing channel excluded.
    private static int[] simulate(boolean improved, int initial, int a, int b, int c) {
        int wait = initial, previous = 0;
        int starts = 1; // The last request will be submitted.
        for (int gap : new int[] {a,b,c}) {
            boolean queued = gap < wait;
            if (!queued) starts++;
            wait = improved ? TapCadence.delay(gap,queued,previous) : oldDelay(gap,queued);
            previous = gap;
        }
        return new int[] {starts,wait};
    }

    public static void main(String[] args) {
        check(TapCadence.delay(100,false,0)==180, "first short interval");
        check(TapCadence.delay(100,true,100)==145, "already coalesced");
        check(TapCadence.delay(110,true,240)==190, "tap after a slow step");
        check(TapCadence.delay(200,false,0)==245, "200 ms rhythm");
        check(TapCadence.delay(320,false,0)==340, "upper bound");
        for (int gap=0; gap<=320; gap++) {
            check(TapCadence.delay(gap,false,320)==oldDelay(gap,false), "initial interval");
            for (int previous=0; previous<=320; previous++) {
                int d = TapCadence.delay(gap,true,previous);
                int old = oldDelay(gap,true);
                check(d>=old && d<=old+35 && d<=340, "bounded slack");
                if (previous<=gap+40 || gap>=240) check(d==old,"steady rhythm");
            }
        }
        for (int initial : new int[] {85,0}) {
            int[] before=simulate(false,initial,240,110,180);
            int[] after=simulate(true,initial,240,110,180);
            check(before[0]==3 && after[0]==2 && before[1]==235 && after[1]==225,
                  "uneven tap burst");
            int improved=0, total=0, starts=0, oldStarts=0, maxExtra=0, sumExtra=0;
            for (int a=90; a<=320; a+=10)
            for (int b=90; b<=320; b+=10)
            for (int c=90; c<=320; c+=10) {
                int[] old=simulate(false,initial,a,b,c);
                int[] cur=simulate(true,initial,a,b,c);
                check(cur[0]<=old[0], "extra loads");
                int extra=cur[1]-old[1];
                check(Math.abs(extra)<=35, "extra final delay");
                if (a==b && b==c) check(extra==0 && cur[0]==old[0], "steady taps");
                if (cur[0]<old[0]) improved++;
                maxExtra=Math.max(extra,maxExtra);
                sumExtra+=extra;
                starts+=cur[0];
                oldStarts+=old[0];
                total++;
            }
            check(improved>0,"expected fewer starts on a subset");
            System.out.println((initial==0 ? "swipe" : "remote")+" 4-step synthetic grid: "
                +total+" combinations, "+improved+" with fewer starts, "
                +oldStarts+" -> "+starts+" starts; added final delay, mean "
                +((double)sumExtra/total)+" ms, max "+maxExtra+" ms");
        }
    }
}
