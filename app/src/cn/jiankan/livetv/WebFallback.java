package cn.jiankan.livetv;

/** Short-lived evidence about the single HLS host allowed by Channels.
 * Never persisted. Use only with an already playing, compatible web page. */
final class WebFallback {
    private static final long SAMPLE_MS = 60000, PREFER_MS = 30000;
    private int failedStation = -1;
    private long failedAt, preferUntil;

    void clear() {
        failedStation = -1;
        failedAt = preferUntil = 0;
    }

    void connectionFailed(int number, long now) {
        if (active(now)) return; // Do not extend a running window.
        if (failedStation >= 0 && failedStation != number &&
                now >= failedAt && now - failedAt <= SAMPLE_MS) {
            failedStation = -1;
            preferUntil = now + PREFER_MS;
        } else {
            failedStation = number;
            failedAt = now;
        }
    }

    boolean active(long now) {
        return now < preferUntil;
    }
}
