package cn.jiankan.livetv;

import android.util.Log;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.hls.HlsManifest;
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist;
import androidx.media3.exoplayer.source.ForwardingTimeline;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.WrappingMediaSource;

/** Override only the default start point, before the first chunk is requested.
 *  No seeks or position corrections while the viewer is watching.
 */
final class LiveWindowSource extends WrappingMediaSource {
    private final GuardedSpeed speed;
    LiveWindowSource(MediaSource source,GuardedSpeed speed) { super(source); this.speed = speed; }

    @Override protected void onChildSourceInfoRefreshed(Timeline timeline) {
        speed.trustClock(false);
        if (timeline.getWindowCount() != 1) {
            refreshSourceInfo(timeline);
            return;
        }
        Timeline.Window first = timeline.getWindow(0, new Timeline.Window());
        long segment = 0, target = 0;
        if (first.manifest instanceof HlsManifest) {
            HlsMediaPlaylist list = ((HlsManifest)first.manifest).mediaPlaylist;
            // Other direct channels only share the adjustment for standard
            // ten-second snapshots of the same type, never a DVR or LL-HLS.
            target = list.targetDurationUs/1000;
            if (!FirstRefresh.eligible(list)) {
                refreshSourceInfo(timeline);
                return;
            }
            if (list.hasProgramDateTime && !list.hasEndTag && !list.segments.isEmpty() &&
                    list.trailingParts.isEmpty() && list.durationUs==first.durationUs) {
                HlsMediaPlaylist.Segment last = list.segments.get(list.segments.size()-1);
                if (!last.hasGapTag) segment = last.durationUs/1000;
            }
        }
        long now = first.getCurrentUnixTimeMs();
        boolean valid = first.isLive() && first.isDynamic && first.isSeekable && !first.isPlaceholder &&
            segment >= 9000 && segment <= 11000;
        long age = now - first.windowStartTimeMs - first.getDurationMs();
        speed.trustClock(valid && first.windowStartTimeMs > 0 && age>=0 && age<=15000);
        long delta = valid ? LiveEdge.start(now,first.windowStartTimeMs,first.getDurationMs(),
                first.getDefaultPositionMs(),segment,target) : 0;
        if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
            Log.d("OnlyTvTiming","window age "+(now-first.windowStartTimeMs-first.getDurationMs())+
                " remaining "+(first.getDurationMs()-first.getDefaultPositionMs())+
                " segment "+segment+" refresh "+target+" advance "+delta);
        if (delta == 0) {
            refreshSourceInfo(timeline);
            return;
        }
        long adjustedUs = first.defaultPositionUs + delta * 1000;
        refreshSourceInfo(new ForwardingTimeline(timeline) {
            @Override public Window getWindow(int index, Window window, long projectionUs) {
                super.getWindow(index, window, projectionUs);
                if (index == 0 && projectionUs == 0) window.defaultPositionUs = adjustedUs;
                return window;
            }
        });
    }
}
