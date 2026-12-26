package cn.jiankan.livetv;

/** Watch only a confirmed web stream. Retries belong to the viewer's selection,
 * even when the activity rebuilds the player after a short-lived recovery. */
final class WebRecovery {
    private static final long FROZEN_MS = 10000, STABLE_MS = 120000;
    private static final int MAX_INTERRUPTS = 3;
    private int interrupts, misses;
    private long firstMiss, stableSince = -1;
    private boolean checkingFrames;

    void reset() {
        interrupts = 0;
        newPage();
    }

    void newPage() {
        misses = 0;
        checkingFrames = false;
        stableSince = -1;
    }

    void interrupted() { interrupts++; }
    boolean exhausted() { return interrupts >= MAX_INTERRUPTS; }
    boolean checkingFrames() { return checkingFrames; }

    // A bound player waiting for data (-5), a stationary video clock or a
    // proven frame counter that stopped advancing (-14) provides evidence.
    // A busy WebView with no answer has its own watchdog.
    boolean frozen(long position, long previous, long now) {
        checkingFrames = position == -14;
        if (position >= 0 && position > previous) {
            misses = 0;
            if (stableSince < 0) stableSince = now;
            if (now - stableSince >= STABLE_MS) interrupts = 0;
            return false;
        }
        stableSince = -1;
        if (position < 0 && position != -5 && position != -14) {
            misses = 0;
            return false;
        }
        if (misses++ == 0) firstMiss = now;
        return misses >= 4 && now - firstMiss >= FROZEN_MS;
    }
}
