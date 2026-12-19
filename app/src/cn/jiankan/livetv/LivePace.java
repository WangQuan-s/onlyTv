package cn.jiankan.livetv;

/**
 * The player may see bursts of 10 s of newly published data. A large buffer
 * right after one such burst does not imply the next one will be on time.
 * Times in milliseconds, from elapsedRealtime except offset and buffer.
 */
final class LivePace {
    private volatile long lastStall = -30000;
    private volatile long lateManifest = -50000;
    private long lowBuffer = -50000;
    private long started = -1;
    private boolean catchingUp, rebuilding;

    void stall(long now) { lastStall = now; }
    void late(long now) { lateManifest = now; }

    // Don't sleep past the end of a known short buffer. Still leave time
    // between successive queries, even when the feed is starved.
    static long retry(long planned,long bufferLeft) {
        if (planned <= 0 || bufferLeft < 0) return planned;
        return Math.min(planned, Math.max(350,bufferLeft-650));
    }

    float adjust(long now,long offset,long buffer,float normal,boolean trusted,boolean cctv1) {
        if (started < 0) started = now;
        normal = Math.max(1f,normal);
        boolean settling = now-started < 2000 || now-lastStall < 25000;
        if (!settling && buffer >= 0 && buffer < 1500) lowBuffer = now;
        boolean risk = now-lateManifest < 45000 || now-lowBuffer < 30000;
        if (!trusted || offset < 10000 || offset > 35000 || settling) {
            catchingUp = rebuilding = false;
            return settling || buffer < 2500 ? 1f : normal;
        }
        // Hysteresis prevents oscillating between slowing down and speeding
        // up as individual chunks arrive. The player keeps the audio pitch.
        if (risk) {
            catchingUp = false;
            if (offset < 20000) rebuilding = true;
            if (offset >= 20450) rebuilding = false;
            return rebuilding ? .985f : 1f;
        }
        rebuilding = false;
        if (buffer < 3000 || offset < 19800) {
            catchingUp = false;
            return 1f;
        }
        if (cctv1 && offset >= 20400 && buffer >= 6000) catchingUp = true;
        return catchingUp ? Math.max(normal,offset >= 22000 ? 1.03f : 1.02f) : normal;
    }

    // A Wi-Fi handover needn't interrupt a healthy decoded stream.
    static boolean keepPicture(long offlineMs, long buffer, long frameAge) {
        return offlineMs < 1400 || (offlineMs < 8000 && buffer >= 500 && frameAge < 500);
    }
}
