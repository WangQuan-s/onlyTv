package cn.jiankan.livetv;

public final class TapCadenceTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static int oldDelay(int gap) {
        return Math.max(125, Math.min(340, gap+45));
    }

    // Four taps arriving while the first requested channel is still loading.
    // For the remote, the first key is held 30ms, followed by its 55ms guard.
    // Count starts only, with the playing channel excluded.
    private static int[] simulate(boolean improved, int initial, int a, int b, int c) {
        int wait = initial;
        int starts = 1; // The last request will be submitted.
        for (int gap : new int[] {a,b,c}) {
            boolean queued = gap < wait;
            if (!queued) starts++;
            wait = improved ? TapCadence.delay(gap,queued) : oldDelay(gap);
        }
        return new int[] {starts,wait};
    }

    public static void main(String[] args) {
        check(TapCadence.delay(100,false)==180, "first short interval");
        check(TapCadence.delay(100,true)==145, "already coalesced");
        check(TapCadence.delay(200,false)==245, "200 ms rhythm");
        check(TapCadence.delay(320,false)==340, "upper bound");
        for (int gap=0; gap<=320; gap++) {
            int d = TapCadence.delay(gap,false);
            check(d>=oldDelay(gap) && d<=oldDelay(gap)+35 && d<=340, "bounded slack");
            check(TapCadence.delay(gap,true)==oldDelay(gap), "already waiting");
            if (gap>=200) check(d==oldDelay(gap), "ordinary rhythm");
        }
        for (int initial : new int[] {85,0}) {
            int[] before=simulate(false,initial,100,170,210);
            int[] after=simulate(true,initial,100,170,210);
            check(before[0]==3 && after[0]==2 && before[1]==255 && after[1]==255,
                  "uneven tap burst");
            int improved=0, total=0, starts=0, oldStarts=0, maxExtra=0, sumExtra=0;
            for (int a=90; a<=320; a+=10)
            for (int b=90; b<=320; b+=10)
            for (int c=90; c<=320; c+=10) {
                int[] old=simulate(false,initial,a,b,c);
                int[] cur=simulate(true,initial,a,b,c);
                check(cur[0]<=old[0], "extra loads");
                int extra=cur[1]-old[1];
                check(extra>=0 && extra<=35, "extra final delay");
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
