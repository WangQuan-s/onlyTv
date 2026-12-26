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
    private static final long DEFAULT_TARGET = 21000, REFILL_RESERVE = 14200;
    private long sampled = -1, priorEdge, priorOffset, refill = -1;
    private long fillStart = -1, lastGrowth = -1, beforeFill;
    private long previousTarget, rebuildTo, target = DEFAULT_TARGET;
    private int steadyIntervals;

    void stall(long now) { lastStall = now; }
    void late(long now) { lateManifest = now; }

    private void stopCatchUp() {
        catchingUp = false;
        pausedAt = -1;
    }

    private void forgetDelivery() {
        sampled = lastGrowth = fillStart = refill = -1;
        steadyIntervals = 0;
        target = DEFAULT_TARGET;
        rebuildTo = 0;
    }

    // offset - buffer measures the age of the downloaded edge independently
    // of playback speed. Add elapsed time to recover the amount downloaded.
    // Count a burst of partial downloads only once, even if it keeps growing.
    private void observe(long now,long offset,long buffer) {
        long edge = offset-buffer;
        long dt = now-sampled;
        long added = priorEdge-edge+dt;
        if (sampled >= 0 && (dt < 0 || dt > 500 || Math.abs(offset-priorOffset) > 250)) {
            forgetDelivery();
        } else if (sampled >= 0 && dt > 0 && added > 5) {
            if (lastGrowth < 0 || now-lastGrowth > 500) {
                fillStart = sampled;
                beforeFill = priorEdge;
            }
            lastGrowth = now;
            if (fillStart >= 0 && now-fillStart <= 4000) {
                long total = beforeFill-edge+(now-fillStart);
                if (total >= 9000 && total <= 11000) {
                    // For progressive loads, estimate the edge available at
                    // first byte. Counting transfer time twice inflates lag.
                    long age = fillStart == sampled ? edge : beforeFill-10000;
                    if (age >= 4000 && age <= 15000) delivery(now,offset,age);
                    fillStart = -1;
                }
            }
        }
        if (refill >= 0 && now-refill > 14000) {
            refill = -1;
            steadyIntervals = 0;
            target = DEFAULT_TARGET;
            rebuildTo = 0;
        }
        priorEdge = edge;
        priorOffset = offset;
        sampled = now;
    }

    private void delivery(long now,long offset,long age) {
        // Budget one 10 s segment, 4 s of jitter and 200 ms of margin.
        // The worse of two deliveries can block acceleration. Slow down
        // only if even the better one shows a deficit and buffer ran low.
        long next = Math.max(20500,Math.min(24000,age+REFILL_RESERVE));
        boolean consecutive = refill >= 0 && now-refill >= 8000 && now-refill <= 12000;
        target = Math.max(next,consecutive ? previousTarget : DEFAULT_TARGET);
        long reserve = Math.min(23500,Math.min(next,previousTarget));
        if (!consecutive) rebuildTo = 0;
        else if (reserve-offset >= 400 && now-thinAt < 15000) rebuildTo = reserve;
        else rebuildTo = Math.min(rebuildTo,reserve);
        // Below 22 s a stopped boost used to need a very recent pause to
        // restart. Four regular intervals also establish a recovered feed.
        boolean steady = consecutive && Math.abs(now-refill-10000) <= 400 &&
            now-fillStart <= 1200 && age <= 7000 && Math.abs(next-previousTarget) <= 400;
        steadyIntervals = steady ? Math.min(4,steadyIntervals+1) : 0;
        previousTarget = next;
        refill = now;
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
        boolean validClock = trusted && offset >= 10000 && offset <= 35000;
        if (!cctv1 && validClock && buffer >= 0 && !settling) {
            observe(now,offset,buffer);
        } else {
            forgetDelivery();
        }
        if (!validClock || settling) {
            stopCatchUp();
            rebuilding = false;
            // A clock outside the trusted window must not let Media3
            // accelerate through a recent low-buffer or late segment.
            return settling || risk || buffer < 2500 ? 1f : normal;
        }
        // Hysteresis prevents oscillating between slowing down and speeding
        // up as individual chunks arrive. The player keeps the audio pitch.
        if (offset >= rebuildTo) rebuildTo = 0;
        if (risk) {
            stopCatchUp();
            if (offset < 20000) rebuilding = true;
            if (offset >= 20450) rebuilding = false;
            return rebuilding || rebuildTo > 0 ? .985f : 1f;
        }
        rebuilding = false;
        if (rebuildTo > 0) {
            stopCatchUp();
            return .985f;
        }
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
            boolean recentPause = pausedAt >= 0 && now-pausedAt < 3000;
            boolean recovered = steadyIntervals >= 4 && offset-target >= 150;
            boolean freshRefill = (recentPause || recovered) && now-thinAt >= 30000 &&
                buffer-(offset-target) >= 14000;
            if (offset <= target) {
                stopCatchUp();
                // Media3 can still request acceleration at a thin live edge.
                if (refill >= 0) return 1f;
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
