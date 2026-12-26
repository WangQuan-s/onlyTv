package cn.jiankan.livetv;

/** One viewer selection, including automatic reconnects. All times are elapsed ms. */
final class NetworkRecovery {
    private static final long STABLE_MS = 120000;
    private static final int[] PAUSE_MS = {5000,15000,30000};
    private long pictureSince = -1;
    private boolean established, earlyUsed;
    private int used;

    void reset() {
        pictureSince = -1;
        established = earlyUsed = false;
        used = 0;
    }

    void shown(long now) {
        if (pictureSince < 0) pictureSince = now;
        established = true;
    }

    void interrupted(long now) {
        // A few good frames between two outages must not renew the allowance.
        if (pictureSince >= 0 && now - pictureSince >= STABLE_MS) {
            used = 0;
            earlyUsed = false;
        }
        pictureSince = -1;
    }

    // The activity also retries a fast failure inside its original tune
    // deadline. A few frames followed by another failure must not loop here.
    boolean takeEarlyRetry() {
        if (earlyUsed) return false;
        earlyUsed = true;
        return true;
    }

    // After the ordinary tune has failed, retry only a previously working
    // channel with actual transport errors. Never poll an unrelated service.
    int nextDelay(boolean transportError) {
        if (!established || !transportError || used >= PAUSE_MS.length) return 0;
        return PAUSE_MS[used++];
    }
}
