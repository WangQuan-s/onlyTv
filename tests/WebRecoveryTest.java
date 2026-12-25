package cn.jiankan.livetv;

public final class WebRecoveryTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        WebRecovery r = new WebRecovery();
        check(!r.frozen(100,-1,0), "First confirmed picture");
        check(!r.frozen(100,100,2500), "Short freeze");
        check(!r.frozen(-5,100,5000), "Bound but buffering");
        check(!r.frozen(100,100,7500), "No advance");
        check(!r.frozen(100,100,12499), "Ten seconds not reached");
        check(r.frozen(-5,100,12500), "Multiple samples spanning ten seconds");
        check(!r.frozen(150,100,13000), "Motion clears stall evidence");
        check(!r.frozen(150,150,15500), "Second freeze starts fresh");
        check(!r.frozen(150,150,25500), "Two reports insufficient even when late");
        check(!r.frozen(-1,150,25501), "Unrecognized document breaks evidence");
        check(!r.frozen(-5,150,25502), "Player replacement");
        check(!r.frozen(-5,150,35502), "Old freeze not carried over");
        r.interrupted();
        r.newPage();
        check(!r.frozen(-5,150,36502), "New document starts fresh");
        r.interrupted();
        r.newPage();
        check(!r.exhausted(), "Two interruptions still permit recovery");
        r.frozen(0,-1,37000);
        r.frozen(119999,0,156999);
        r.interrupted();
        check(r.exhausted(), "Brief success does not renew automatic retries");
        r.reset();
        check(!r.exhausted(), "Manual selection starts fresh");
        r.interrupted();
        r.interrupted();
        r.newPage();
        for (int i=0;i<=120000;i+=2500) r.frozen(i,i-2500,160000+i);
        r.interrupted();
        check(!r.exhausted(), "Sustained playback restores retry allowance");
        System.out.println("Passed web stall confirmation and retry limit checks.");
    }
}
