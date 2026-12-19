package cn.jiankan.livetv;

import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.source.ForwardingTimeline;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.WrappingMediaSource;

/** Override only the default start point, before the first chunk is requested.
 *  No seeks or position corrections while the viewer is watching.
 */
final class LiveWindowSource extends WrappingMediaSource {
    LiveWindowSource(MediaSource source) { super(source); }

    @Override protected void onChildSourceInfoRefreshed(Timeline timeline) {
        if (timeline.getWindowCount() != 1) {
            refreshSourceInfo(timeline);
            return;
        }
        Timeline.Window first = timeline.getWindow(0, new Timeline.Window());
        long delta = first.isLive() && first.isDynamic && first.isSeekable && !first.isPlaceholder
            ? LiveEdge.advance(first.getCurrentUnixTimeMs(), first.windowStartTimeMs,
                first.getDurationMs(), first.getDefaultPositionMs()) : 0;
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
