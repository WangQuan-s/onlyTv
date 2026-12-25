package cn.jiankan.livetv;

/** Delay for consecutive steps while the selected channel is still loading. */
final class TapCadence {
    private TapCadence() {}

    static int delay(long gap, boolean queued) {
        // The first short interval can underestimate the next one. Allow
        // up to 35 ms extra only when the previous request already started.
        // Once taps are being grouped, use the measured rhythm directly.
        long extra = queued ? 0 : Math.min(35L, Math.max(0L, (200L-gap)/2));
        return (int)Math.max(125L, Math.min(340L, gap+45+extra));
    }
}
