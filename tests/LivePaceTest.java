package cn.jiankan.livetv;

public final class LivePaceTest {
    private static void expect(float target, float actual) {
        if (Math.abs(target-actual) > .0001f) throw new AssertionError(actual+" instead of "+target);
    }
    public static void main(String[] args) {
        LivePace pace = new LivePace();
        expect(1,pace.adjust(0,21000,8000,1.03f,true,true));
        expect(1,pace.adjust(2000,20000,5400,1,true,true));
        expect(1.02f,pace.adjust(2100,20600,6200,1,true,true));
        expect(1.02f,pace.adjust(3200,20100,4000,1,true,true));
        expect(1,pace.adjust(4700,19400,2499,1.03f,true,true));
        expect(1,pace.adjust(4800,20000,3000,1,true,true));
        expect(1.02f,pace.adjust(4900,20700,12000,1,true,true));
        expect(1,pace.adjust(5000,18890,11500,1.03f,true,true));
        expect(1,pace.adjust(5100,19000,11500,1,false,true));
        expect(1.008f,pace.adjust(5200,19000,11500,1.008f,false,true));
        expect(1,pace.adjust(5300,45000,11500,1,true,true));
        pace.stall(6000);
        expect(1,pace.adjust(30999,19500,8000,1.03f,true,true));
        expect(1.02f,pace.adjust(31000,20700,8000,1,true,true));
        expect(1.03f,pace.adjust(31010,22100,9000,1,true,true));
        expect(1,pace.adjust(31020,19500,10,1.03f,false,true));
        // Low buffer must suppress acceleration after a new 10s burst.
        expect(.985f,pace.adjust(31090,18900,10400,1.03f,true,true));
        expect(.985f,pace.adjust(46000,19400,8800,1.03f,true,true));
        expect(1,pace.adjust(47000,20460,7800,1.03f,true,true));
        expect(1,pace.adjust(61019,20900,7800,1.03f,true,true));
        expect(1.02f,pace.adjust(61020,20900,7800,1,true,true));
        // The late-publication signal also covers 02 and 21.
        LivePace second = new LivePace();
        expect(1,second.adjust(0,20100,8200,1,true,false));
        second.late(4000);
        expect(.985f,second.adjust(4200,19100,7100,1.03f,true,false));
        expect(1,second.adjust(4300,19100,7100,.985f,false,false));
        expect(1,second.adjust(48999,20300,7100,1.03f,true,false));
        expect(1,second.adjust(49000,20300,7100,1,true,false));
        expect(1.01f,second.adjust(49100,20300,7100,1.01f,true,false));
        LivePace delayed = new LivePace();
        expect(1,delayed.adjust(0,24000,12000,1,true,false));
        expect(1,delayed.adjust(9999,24000,12000,1,true,false));
        expect(1,delayed.adjust(10000,24000,8999,1,true,false));
        expect(1,delayed.adjust(10100,21999,9000,1,true,false));
        expect(1.02f,delayed.adjust(10200,22000,9000,1,true,false));
        expect(1.03f,delayed.adjust(10300,21999,7000,1.03f,true,false));
        expect(1.02f,delayed.adjust(10400,21800,6000,1,true,false));
        expect(1,delayed.adjust(10500,21800,5999,1,true,false));
        expect(1,delayed.adjust(10600,24000,11000,1,false,false));
        delayed.stall(11000);
        expect(1,delayed.adjust(35999,24000,11000,1,true,false));
        expect(1.02f,delayed.adjust(36000,24000,11000,1,true,false));
        delayed.late(36100);
        expect(1,delayed.adjust(81099,24000,11000,1,true,false));
        expect(1.02f,delayed.adjust(81100,24000,11000,1,true,false));
        expect(1,delayed.adjust(81200,21000,11000,1,true,false));
        simulate(1f,6600);
        simulate(1.008f,6600);
        simulate(1f,8000);
        if (LivePace.retry(0,2500)!=0 || LivePace.retry(1500,-1)!=1500 ||
                LivePace.retry(1500,1300)!=650 || LivePace.retry(1000,900)!=350 ||
                LivePace.retry(500,2400)!=500 || LivePace.retry(250,0)!=250)
            throw new AssertionError("Unexpected deadline-aware retry");
        if (!LivePace.keepPicture(1399,0,800) || LivePace.keepPicture(1400,0,0)
                || !LivePace.keepPicture(3200,1600,80) || LivePace.keepPicture(3500,6000,500)
                || LivePace.keepPicture(4000,499,100) || LivePace.keepPicture(8000,8000,10))
            throw new AssertionError("Lost network grace period");
        System.out.println("Passed catch-up, low buffer, stall and handover checks.");
    }

    // One complete segment every 10 s. Model the player returning to
    // normal speed at 21 s. This is not a measurement on a TV.
    private static void simulate(float playerRate,int age) {
        LivePace session = new LivePace();
        double offset = 24000;
        int reached = -1;
        long minimumBuffer = Long.MAX_VALUE;
        for (int t=0; t<240000; t+=100) {
            long lag = Math.round(offset);
            long buffer = lag-age-t%10000;
            minimumBuffer = Math.min(minimumBuffer,buffer);
            if (reached < 0 && lag <= 21000) reached = t;
            float normal = lag>21000 ? playerRate : 1f;
            float rate = session.adjust(t,lag,buffer,normal,true,false);
            if (rate>1.0201f || rate<1 || (rate>normal && (buffer<6000 || lag<=21000)))
                throw new AssertionError("Unsafe catch-up");
            offset -= (rate-1)*100;
        }
        System.out.println("Synthetic 240s stream at "+playerRate+"x, age "+age+"ms, initial 24000ms -> "
            +Math.round(offset)+"ms, reached target at "+reached+"ms, minimum buffer "+minimumBuffer+"ms");
        if (age == 8000) {
            if (Math.round(offset) != 21874 || minimumBuffer < 3900)
                throw new AssertionError("Late delivery lost reserve");
            return;
        }
        if (reached < 0 || reached > 200000 || minimumBuffer < 4000)
            throw new AssertionError("Slow or unsafe recovery");
        if (offset<20998 || offset>21001) throw new AssertionError("Unexpected offset "+offset);
    }
}
