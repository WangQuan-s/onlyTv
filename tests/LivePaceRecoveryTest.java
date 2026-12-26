package cn.jiankan.livetv;

/** No wall clock or player dependencies. All durations in milliseconds. */
public final class LivePaceRecoveryTest {
    private static int checks;

    private static void expect(float expected, float actual) {
        if (Math.abs(expected-actual) > .0001f)
            throw new AssertionError("Expected "+expected+" but got "+actual+" at check "+(checks+1));
        checks++;
    }

    private static float rate(LivePace p, long now, int buffer, boolean cctv1) {
        return p.adjust(now,24000,buffer,1f,true,cctv1);
    }

    private static LivePace settled(boolean cctv1) {
        LivePace p = new LivePace();
        rate(p,0,11000,cctv1);
        p.stall(10000);
        return p;
    }

    private static LivePace paused() {
        LivePace p = new LivePace();
        rate(p,0,11000,false);
        expect(1.02f,p.adjust(10000,22000,9000,1f,true,false));
        expect(1.008f,p.adjust(16000,21880,5999,1.008f,true,false));
        return p;
    }

    private static void refillChecks() {
        LivePace p = paused();
        // Partial refills around 6 s must neither resume nor extend the boost.
        expect(1f,p.adjust(16200,21880,6000,1f,true,false));
        expect(1f,p.adjust(16500,21880,5500,1f,true,false));
        expect(1f,p.adjust(18000,21880,8999,1f,true,false));
        expect(1f,p.adjust(18200,21880,9000,1f,true,false));
        expect(1f,p.adjust(18800,21880,14879,1f,true,false));
        expect(1.02f,p.adjust(18999,21880,14880,1f,true,false));
        expect(1.03f,p.adjust(19000,21880,8000,1.03f,true,false));
        expect(1.02f,p.adjust(19100,21001,6000,1f,true,false));
        expect(1f,p.adjust(19200,21000,9500,1f,true,false));
        expect(1f,p.adjust(19300,21001,9500,1f,true,false));

        p = paused();
        expect(1f,p.adjust(18000,21880,3000,1f,true,false));
        expect(1f,p.adjust(18900,21880,7000,1f,true,false));
        expect(1f,p.adjust(19000,21880,15000,1f,true,false));
        expect(1.02f,p.adjust(19100,22000,9000,1f,true,false));

        p = paused();
        expect(1f,p.adjust(17000,21880,3900,1f,true,false));
        expect(1f,p.adjust(18000,21880,15000,1f,true,false));
        expect(1.02f,p.adjust(45000,22300,15000,1f,true,false));
        expect(1f,p.adjust(46000,21880,5300,1f,true,false));
        expect(1f,p.adjust(46999,21880,15000,1f,true,false));
        expect(1.02f,p.adjust(47000,21880,15000,1f,true,false));

        // A refill without a previous boost does not qualify.
        p = new LivePace();
        rate(p,0,11000,false);
        expect(1f,p.adjust(16000,21880,5999,1f,true,false));
        expect(1f,p.adjust(17000,21880,15000,1f,true,false));

        // A single invalid sample cancels a pending resumption.
        for (int[] sample : new int[][]{{21880,2999,1},{21880,-1,1},{21880,6000,0},
                {21000,6000,1},{35001,6000,1}}) {
            p = paused();
            expect(1f,p.adjust(16100,sample[0],sample[1],1f,sample[2]==1,false));
            expect(1f,p.adjust(17000,21880,15000,1f,true,false));
        }
        p = paused();
        p.stall(16100);
        expect(1f,p.adjust(17000,21880,9000,1.03f,true,false));
        p = paused();
        p.late(16100);
        expect(1f,p.adjust(17000,21880,9000,1.03f,true,false));
    }

    private static void deliveryChecks() {
        for (int transfer : new int[]{0,600,2000,3200}) {
            LivePace p = new LivePace();
            for (int t=0; t<=20000+transfer; t+=100) {
                int within = t%10000;
                int published = t-within;
                if (t>=10000 && within<transfer) published -= 10000-10000*within/transfer;
                int buffer = 13500-t+published;
                float rate = p.adjust(t,21500,buffer,1f,true,false);
                if (t==10000+transfer) expect(1f,rate); // One shortage is insufficient.
                if (t==20000+transfer) expect(.985f,rate);
            }
            // End the slowdown as soon as the reserve has been restored.
            for (int i=1; i<=4; i++) {
                int offset = 21500+i*175;
                expect(i==4 ? 1f : .985f,p.adjust(20000+transfer+i*100,offset,
                    offset-8000-transfer-i*100,1f,true,false));
            }
        }
        for (String kind : new String[]{"healthy","untrusted","gap","seek","slow","stall","cctv1","late"}) {
            LivePace p = new LivePace();
            float rate = 0;
            for (int t=0; t<=20000; t+=100) {
                if (kind.equals("gap") && t>=15000 && t<16000) continue;
                if (kind.equals("late") && t==15000) p.late(t);
                if (kind.equals("stall") && t==15000) p.stall(t);
                int offset = kind.equals("seek") && t==15000 ? 23000 : 21500;
                int age = kind.equals("healthy") ? 7000 : 8000;
                int buffer = offset-age-t%10000;
                if (kind.equals("slow") && t>=10000 && t<17000) buffer -= 10000-10*(t-10000)/7;
                rate = p.adjust(t,offset,buffer,1f,!(kind.equals("untrusted") && t==15000),kind.equals("cctv1"));
            }
            if (kind.equals("late")) expect(.985f,rate);
            else if (kind.equals("cctv1")) expect(1.02f,rate);
            else expect(1f,rate);
        }
    }

    public static void main(String[] args) {
        refillChecks();
        deliveryChecks();
        for (boolean cctv1 : new boolean[]{false,true}) {
            float catchUp = cctv1 ? 1.03f : 1.02f;
            LivePace p = settled(cctv1);
            // A new ten-second segment arrives just before protection ends.
            expect(1f,rate(p,34900,1000,cctv1));
            expect(1f,rate(p,35000,10900,cctv1));
            expect(1f,rate(p,64899,10900,cctv1));
            expect(catchUp,rate(p,64900,10900,cctv1));

            // A missing or implausible clock must not bypass recovery.
            for (int offset : new int[]{24000, -1, 36000}) {
                p = settled(cctv1);
                rate(p,34900,1000,cctv1);
                boolean trusted = offset != 24000;
                expect(1f,p.adjust(35000,offset,10900,1.03f,trusted,cctv1));
                expect(1f,p.adjust(64899,offset,10900,1.03f,trusted,cctv1));
                expect(1.03f,p.adjust(64900,offset,10900,1.03f,trusted,cctv1));
            }

            // First-fill samples do not extend the normal startup guard.
            p = new LivePace();
            expect(1f,rate(p,0,600,cctv1));
            expect(1f,rate(p,1999,1000,cctv1));
            expect(catchUp,rate(p,10000,11000,cctv1));

            // A missing reading, or exactly 1.5 seconds, is not starvation.
            for (int b : new int[]{-1,1500,8000}) {
                p = settled(cctv1);
                expect(1f,rate(p,34999,b,cctv1));
                expect(catchUp,rate(p,35000,11000,cctv1));
            }

            // The last low sample wins, even across two separate stalls.
            p = settled(cctv1);
            rate(p,22000,900,cctv1);
            p.stall(25000);
            rate(p,49100,1499,cctv1);
            expect(1f,rate(p,50000,10900,cctv1));
            expect(1f,rate(p,79099,10900,cctv1));
            expect(catchUp,rate(p,79100,10900,cctv1));

            // A late playlist still has its own longer protection window.
            p = settled(cctv1);
            p.late(30000);
            rate(p,34900,500,cctv1);
            expect(1f,rate(p,74999,11000,cctv1));
            expect(catchUp,rate(p,75000,11000,cctv1));
        }
        System.out.println("Passed "+checks+" overlapping live pace protection checks.");
    }
}
