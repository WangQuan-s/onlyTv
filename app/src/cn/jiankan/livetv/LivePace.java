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
    private long pausedAt = -1;
    private long thinAt = -50000;
    private boolean catchingUp, rebuilding;

    void stall(long now) { lastStall = now; }
    void late(long now) { lateManifest = now; }

    private void stopCatchUp() {
        catchingUp = false;
        pausedAt = -1;
    }

    // Don't sleep past the end of a known short buffer. Still leave time
    // between successive queries, even when the feed is starved.
    static long retry(long planned,long bufferLeft) {
        if (planned <= 0 || bufferLeft < 0) return planned;
        return Math.min(planned, Math.max(350,bufferLeft-650));
    }

    float adjust(long now,long offset,long buffer,float normal,boolean trusted,boolean cctv1) {
        if (started < 0) started = now;
        normal = Math.max(1f,normal);
        boolean starting = now-started < 2000;
        boolean settling = starting || now-lastStall < 25000;
        // After startup, a near-empty buffer restarts its own protection
        // even if an earlier stall is still suppressing catch-up.
        if (!starting && buffer >= 0 && buffer < 1500) lowBuffer = now;
        if (!starting && buffer >= 0 && buffer < 4000) thinAt = now;
        boolean risk = now-lateManifest < 45000 || now-lowBuffer < 30000;
        if (!trusted || offset < 10000 || offset > 35000 || settling) {
            stopCatchUp();
            rebuilding = false;
            // A clock outside the trusted window must not let Media3
            // accelerate through a recent low-buffer or late segment.
            return settling || risk || buffer < 2500 ? 1f : normal;
        }
        // Hysteresis prevents oscillating between slowing down and speeding
        // up as individual chunks arrive. The player keeps the audio pitch.
        if (risk) {
            stopCatchUp();
            if (offset < 20000) rebuilding = true;
            if (offset >= 20450) rebuilding = false;
            return rebuilding ? .985f : 1f;
        }
        rebuilding = false;
        if (buffer < 3000 || offset < 19800) {
            stopCatchUp();
            return 1f;
        }
        if (!cctv1) {
            // A rebuffer can leave Media3 holding a larger live offset even
            // after delivery has recovered. Reclaim only the excess, without
            // seeking through the programme or lowering the startup reserve.
            // A regular segment boundary can briefly take the buffer below
            // 6 s. Drop the boost immediately, but allow the same recovery
            // to finish after a refill. Only the first dip starts the timer.
            // For a resumed boost below 22 s, budget the remaining advance,
            // one normal 10 s segment and 4 s for delayed delivery.
            boolean freshRefill = pausedAt >= 0 && now-pausedAt < 3000 &&
                now-thinAt >= 30000 && buffer-(offset-21000) >= 14000;
            if (offset <= 21000) {
                stopCatchUp();
            } else if (buffer < 6000) {
                if (catchingUp) pausedAt = now;
                catchingUp = false;
            } else if (now-started >= 10000 && buffer >= 9000 &&
                    (offset >= 22000 || freshRefill)) {
                catchingUp = true;
                pausedAt = -1;
            }
            return catchingUp ? Math.max(normal,1.02f) : normal;
        }
        if (offset >= 20400 && buffer >= 6000) catchingUp = true;
        return catchingUp ? Math.max(normal,offset >= 22000 ? 1.03f : 1.02f) : normal;
    }

    // A Wi-Fi handover needn't interrupt a healthy decoded stream.
    static boolean keepPicture(long offlineMs, long buffer, long frameAge) {
        return offlineMs < 1400 || (offlineMs < 8000 && buffer >= 500 && frameAge < 500);
    }
}
