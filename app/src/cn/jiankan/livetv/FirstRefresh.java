package cn.jiankan.livetv;

import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import androidx.media3.common.C;
import androidx.media3.exoplayer.hls.playlist.*;
import androidx.media3.exoplayer.upstream.ParsingLoadable.Parser;

/** Align ordinary live refreshes with the published segment clock. Only the
 * tracker's local reload hint changes, never the response body, URLs,
 * segment timestamps, or the advertised durations of individual segments. */
final class FirstRefresh implements HlsPlaylistParserFactory {
    private final DefaultHlsPlaylistParserFactory standard = new DefaultHlsPlaylistParserFactory();

    private final OpeningPlaylist requests;
    private long rechecked = Long.MIN_VALUE;
    private long lateUntil;

    private final GuardedSpeed speed;
    FirstRefresh(OpeningPlaylist requests, GuardedSpeed speed) {
        this.requests = requests;
        this.speed = speed;
    }

    @Override public Parser<HlsPlaylist> createPlaylistParser() {
        return timed(standard.createPlaylistParser(),true,null);
    }

    static boolean eligible(HlsMediaPlaylist p) {
        if (!p.hasProgramDateTime || p.hasEndTag || !p.tags.contains("#EXT-X-TARGETDURATION:10") ||
                p.playlistType != HlsMediaPlaylist.PLAYLIST_TYPE_UNKNOWN ||
                p.partTargetDurationUs != C.TIME_UNSET || p.startOffsetUs != C.TIME_UNSET ||
                p.segments.isEmpty() || !p.trailingParts.isEmpty() || p.serverControl.canBlockReload)
            return false;
        HlsMediaPlaylist.Segment last = p.segments.get(p.segments.size()-1);
        return !last.hasGapTag && last.durationUs>=9000000 && last.durationUs<=11000000;
    }

    private Parser<HlsPlaylist> timed(Parser<HlsPlaylist> parse,boolean initial,HlsMediaPlaylist previous) {
        return (uri,input) -> {
            HlsPlaylist raw = parse.parse(uri,input);
            if (!(raw instanceof HlsMediaPlaylist)) return raw;
            HlsMediaPlaylist p = (HlsMediaPlaylist)raw;
            if (p.targetDurationUs != 10000000 || !eligible(p)) return raw;
            long extra = 0;
            // With an unchanged playlist the stock tracker waits another
            // half segment (usually 5 s). Allow at most two short rechecks
            // per sequence. Errors always return the original snapshot.
            if (previous != null && !p.isNewerThan(previous) &&
                    previous.mediaSequence == p.mediaSequence &&
                    previous.segments.size()==p.segments.size() && previous.baseUri.equals(p.baseUri)) {
                long wait = LiveEdge.retryDelay(System.currentTimeMillis()-p.getEndTimeUs()/1000,
                    p.mediaSequence,rechecked);
                wait = speed.retryWait(wait);
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                    Log.d("OnlyTvTiming","playlist repeated waitMs " + wait);
                if (wait == 0) return raw;
                lateUntil = SystemClock.elapsedRealtime()+45000;
                rechecked = p.mediaSequence;
                long before = SystemClock.elapsedRealtime();
                try {
                    byte[] data = requests.recheck(uri,wait);
                    if (data == null) return raw;
                    HlsPlaylist retry = parse.parse(uri,new ByteArrayInputStream(data));
                    if (!(retry instanceof HlsMediaPlaylist)) return raw;
                    HlsMediaPlaylist newer = (HlsMediaPlaylist)retry;
                    if (!newer.isNewerThan(p) && eligible(newer) && newer.mediaSequence == p.mediaSequence
                            && newer.segments.size() == p.segments.size() && newer.getEndTimeUs()==p.getEndTimeUs()) {
                        long delay = LiveEdge.lastChance(System.currentTimeMillis()-p.getEndTimeUs()/1000,
                            SystemClock.elapsedRealtime()-before);
                        if (delay == 0) return raw;
                        delay = speed.retryWait(delay);
                        if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                            Log.d("OnlyTvTiming","playlist last chance " + delay);
                        data = requests.recheck(uri,delay);
                        if (data == null) return raw;
                        retry = parse.parse(uri,new ByteArrayInputStream(data));
                        if (!(retry instanceof HlsMediaPlaylist)) return raw;
                        newer = (HlsMediaPlaylist)retry;
                    }
                    if (!newer.isNewerThan(p) || !eligible(newer) ||
                            newer.getEndTimeUs() <= p.getEndTimeUs()) return raw;
                    p = newer;
                    extra = SystemClock.elapsedRealtime()-before;
                    if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                        Log.d("OnlyTvTiming","playlist recoveredMs " + extra);
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                } catch (IOException | RuntimeException invalid) {
                    return raw; // Media3 still has the original, valid snapshot.
                }
            }
            HlsMediaPlaylist.Segment last = p.segments.get(p.segments.size()-1);
            long now = System.currentTimeMillis();
            long interval = initial
                ? LiveEdge.refresh(now,p.startTimeUs/1000,p.durationUs/1000,last.durationUs/1000)
                : LiveEdge.followUp(now,p.startTimeUs/1000,p.durationUs/1000,last.durationUs/1000,
                    SystemClock.elapsedRealtime() < lateUntil);
            // The tracker subtracts load duration from its scheduled delay.
            if (extra > 0) interval = Math.min(11400,(interval == 0 ? 10000 : interval)+extra);
            if (interval == 0) return raw;
            // The Media3 tracker schedules the next request from the
            // snapshot's target duration. Use a private copy for that timer.
            return new HlsMediaPlaylist(p.playlistType,p.baseUri,p.tags,p.startOffsetUs,
                p.preciseStart,p.startTimeUs,p.hasDiscontinuitySequence,p.discontinuitySequence,
                p.mediaSequence,p.version,interval*1000,p.partTargetDurationUs,p.hasIndependentSegments,
                p.hasEndTag,p.hasProgramDateTime,p.protectionSchemes,p.segments,p.trailingParts,
                p.serverControl,p.renditionReports);
        };
    }

    @Override public Parser<HlsPlaylist> createPlaylistParser(HlsMultivariantPlaylist master,
            HlsMediaPlaylist previous) {
        return timed(standard.createPlaylistParser(master,previous),false,previous);
    }
}
