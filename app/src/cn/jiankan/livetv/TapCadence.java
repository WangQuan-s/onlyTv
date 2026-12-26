package cn.jiankan.livetv;

/** Delay for consecutive steps while the selected channel is still loading. */
final class TapCadence {
    private TapCadence() {}

    static int delay(long gap, boolean queued, long previousGap) {
        // A brief, faster tap within a burst often goes back to the earlier
        // rhythm. Ignore small changes and keep the single-tap path separate.
        long slack = queued ? Math.min(240-gap,(previousGap-gap-40)/2) : (200-gap)/2;
        long extra = Math.min(35L,Math.max(0L,slack));
        return (int)Math.max(125L, Math.min(340L, gap+45+extra));
    }
}
