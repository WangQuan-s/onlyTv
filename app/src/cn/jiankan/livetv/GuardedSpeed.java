package cn.jiankan.livetv;

import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl;
import androidx.media3.exoplayer.LivePlaybackSpeedControl;

/** Preserve Media3's live target, rebuffer accounting and seek overrides. */
final class GuardedSpeed implements LivePlaybackSpeedControl {
    private final LivePlaybackSpeedControl normal = new DefaultLivePlaybackSpeedControl.Builder().build();
    private final LivePace pace = new LivePace();
    private boolean enabled, overridden;
    private final boolean cctv1;
    private boolean trusted;
    // The playlist loader reads a single monotonic deadline, never the
    // player itself. Discard stale samples after a pause or an abandoned load.
    private volatile long sampledAt = -5000;
    private volatile long deadline;
    private volatile float rate = 1f;
    float rate() { return rate; }
    long retryWait(long planned) {
        if (planned <= 0) return planned;
        long now = SystemClock.elapsedRealtime();
        pace.late(now);
        return LivePace.retry(planned,now-sampledAt > 1200 ? -1 : Math.max(0,deadline-now));
    }
    void trustClock(boolean trusted) { this.trusted = trusted; }

    GuardedSpeed(boolean cctv1) { this.cctv1 = cctv1; }

    @Override public void setLiveConfiguration(MediaItem.LiveConfiguration config) {
        normal.setLiveConfiguration(config);
        enabled = config.targetOffsetMs != C.TIME_UNSET &&
            config.minPlaybackSpeed == .985f && config.maxPlaybackSpeed >= 1.03f;
    }
    @Override public void setTargetLiveOffsetOverrideUs(long value) {
        normal.setTargetLiveOffsetOverrideUs(value);
        overridden = value != C.TIME_UNSET;
    }
    @Override public long getTargetLiveOffsetUs() { return normal.getTargetLiveOffsetUs(); }
    void pauseCatchUp() { pace.stall(SystemClock.elapsedRealtime()); }
    @Override public void notifyRebuffer() {
        normal.notifyRebuffer();
        pauseCatchUp();
    }
    @Override public float getAdjustedPlaybackSpeed(long offsetUs,long bufferUs) {
        float speed = normal.getAdjustedPlaybackSpeed(offsetUs,bufferUs);
        if (!enabled || overridden || offsetUs == C.TIME_UNSET || bufferUs == C.TIME_UNSET) {
            sampledAt = -5000;
            return rate = speed;
        }
        long now = SystemClock.elapsedRealtime();
        if (now-sampledAt >= 80) {
            deadline = now+Math.max(0,bufferUs/1030);
            sampledAt = now;
        }
        return rate = pace.adjust(now,offsetUs/1000,bufferUs/1000,speed,trusted,cctv1);
    }
}
