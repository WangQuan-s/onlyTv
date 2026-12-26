package cn.jiankan.livetv;

public final class NetworkRecoveryTest {
    private static void check(boolean ok,String reason) {
        if (!ok) throw new AssertionError(reason);
    }
    public static void main(String[] args) {
        NetworkRecovery r = new NetworkRecovery();
        check(r.nextDelay(true)==0,"cold tune deadline");
        check(r.takeEarlyRetry()&&!r.takeEarlyRetry(),"one early retry");
        r.shown(1);
        r.interrupted(500);
        check(r.nextDelay(false)==0,"no network evidence");
        check(r.nextDelay(true)==5000,"first delayed reconnect");
        r.shown(10000);
        r.interrupted(129999);
        check(!r.takeEarlyRetry(),"flash of picture did not reset early retry");
        check(r.nextDelay(true)==15000,"short play cannot renew allowance");
        r.interrupted(300000);
        check(r.nextDelay(true)==30000,"offline time is not playback");
        check(r.nextDelay(true)==0,"bounded retries");
        r.shown(310000);
        r.interrupted(430000);
        check(r.takeEarlyRetry(),"stable playback restores early retry");
        check(r.nextDelay(true)==5000,"stable playback restores allowance");
        r.reset();
        check(r.takeEarlyRetry(),"new selection restores early retry");
        check(r.nextDelay(true)==0,"never carry an outage to another station");
        r.shown(450000);
        r.interrupted(451000);
        check(r.nextDelay(true)==5000,"new session");
        System.out.println("Passed network recovery evidence, timing, limit and reset checks.");
    }
}
