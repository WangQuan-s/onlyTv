package cn.jiankan.livetv;

import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.source.MediaSource;

/** One player at a time. All state transitions are serialized on the UI thread. */
final class DirectPlayer {
    interface Listener {
        void onPlaying();
        void onFailed(boolean transientFailure, boolean connection);
    }

    private static final long START_MS = 4400;
    private static final long DECODER_GRACE_MS = 1600;
    private static final long STALL_MS = 7000;
    private final FrameLayout layer;
    private final Listener listener;
    private Session current;
    private int failureStatus;

    DirectPlayer(FrameLayout layer, Listener listener) {
        this.layer = layer;
        this.listener = listener;
    }

    void start(Channels.Station station, OpeningPlaylist opening, boolean restoring) {
        stop();
        failureStatus = 0;
        Session session = new Session();
        current = session;
        try {
            session.begin(station,opening,restoring);
        } catch (RuntimeException | LinkageError unavailable) {
            session.fail();
        }
    }

    boolean hasPicture() { return current != null && current.playing; }
    int failureStatus() { return failureStatus; }

    boolean keepPicture(long offlineMs) {
        if (!hasPicture()) return false;
        current.speed.pauseCatchUp();
        return LivePace.keepPicture(offlineMs,current.player.getTotalBufferedDuration(),
            SystemClock.elapsedRealtime()-current.motion);
    }

    void stop() {
        Session old = current;
        current = null;
        if (old != null) old.close();
    }

    private final class Session implements TextureView.SurfaceTextureListener, Player.Listener {
        private final Handler ui = new Handler(Looper.getMainLooper());
        // The incoming page is prepared underneath. Keep its UI out of
        // the letterbox bars of 4:3 and other non-widescreen broadcasts.
        private final FrameLayout picture = new FrameLayout(layer.getContext());
        private final TextureView screen = new TextureView(layer.getContext());
        private long motion = SystemClock.elapsedRealtime();
        private long previous = Long.MIN_VALUE;
        private boolean playing, playerError;
        private float aspect;
        private ExoPlayer player;
        private Surface surface;
        private OpeningPlaylist playlist;
        private GuardedSpeed speed;
        private long bufferingSince = -1;

        void begin(Channels.Station station, OpeningPlaylist opening, boolean restoring) {
            playlist = opening != null ? opening : new OpeningPlaylist(station.directUrl);
            ui.postDelayed(this::checkProgress, START_MS);
            screen.setOpaque(false);
            screen.setSurfaceTextureListener(this);
            picture.setBackgroundColor(android.graphics.Color.BLACK);
            picture.addView(screen, new FrameLayout.LayoutParams(-1,-1));
            layer.addView(picture, new FrameLayout.LayoutParams(-1,-1));
            speed = new GuardedSpeed(station.no == 1);
            if (restoring) speed.pauseCatchUp();
            player = new ExoPlayer.Builder(layer.getContext())
                .setLivePlaybackSpeedControl(speed)
                .setRenderersFactory(new LiveRenderers(layer.getContext())
                    .setEnableDecoderFallback(true))
                .setLoadControl(new DefaultLoadControl.Builder()
                    // Resume fetching earlier after a full buffer, without
                    // increasing the startup threshold or the memory ceiling.
                    .setBufferDurationsMs(8500,18000,350,1500)
                    .setPrioritizeTimeOverSizeThresholds(true).build())
                .build();
            player.addListener(this);
            player.setVolume(0f);
            // These stations publish complete ~10s segments. Stay near the last
            // available one, leaving room to reload the playlist between segments.
            MediaItem item = new MediaItem.Builder()
                .setUri(station.directUrl).setMimeType(MimeTypes.APPLICATION_M3U8)
                .setLiveConfiguration(new MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(18100).setMinPlaybackSpeed(.985f)
                    .setMaxPlaybackSpeed(1.03f).build()).build();
            HlsMediaSource.Factory streams = new HlsMediaSource.Factory(playlist);
            streams.setLoadErrorHandlingPolicy(playlist);
            streams.setPlaylistParserFactory(new FirstRefresh(playlist,speed));
            MediaSource source = streams.createMediaSource(item);
            player.setMediaSource(new LiveWindowSource(source,speed));
            player.prepare();
            player.play();
        }

        @Override public void onPlayerError(PlaybackException error) {
            if (current != this || playerError) return;
            playerError = true;
            int code = error.errorCode;
            // Only established channels get a single native reconnect.
            // A rejected URL or a rate limit should not be retried here.
            for (Throwable cause=error.getCause();cause!=null;cause=cause.getCause()) {
                if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
                    int status = ((HttpDataSource.InvalidResponseCodeException)cause).responseCode;
                    failureStatus = status;
                    boolean temporary = OpeningPlaylist.connectionError(status);
                    fail(temporary,temporary);
                    return;
                }
                if (cause instanceof HlsPlaylistTracker.PlaylistStuckException ||
                        cause instanceof HlsPlaylistTracker.PlaylistResetException) {
                    fail(true);
                    return;
                }
            }
            boolean connection = OpeningPlaylist.networkCode(code);
            fail(connection || code == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,connection);
        }
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_ENDED) fail();
            if (current != this || !playing) return;
            if (state == Player.STATE_BUFFERING && bufferingSince < 0) {
                speed.pauseCatchUp();
                bufferingSince = SystemClock.elapsedRealtime();
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                    Log.d("OnlyTvTiming","rebuffer start");
            } else if (bufferingSince >= 0 && state == Player.STATE_READY) {
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                    Log.d("OnlyTvTiming","rebufferMs " + (SystemClock.elapsedRealtime()-bufferingSince));
                bufferingSince = -1;
            }
        }

        @Override public void onVideoSizeChanged(VideoSize size) {
            if (current != this || size.width <= 0 || size.height <= 0) return;
            aspect = size.width * size.pixelWidthHeightRatio / size.height;
            fit();
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture image, int w, int h) {
            if (current != this) return;
            try {
                surface = new Surface(image);
                player.setVideoSurface(surface);
                fit();
            } catch (RuntimeException unavailable) {
                fail();
            }
        }

        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture image, int w, int h) {
            fit();
        }

        private void fit() {
            int w = screen.getWidth(), h = screen.getHeight();
            if (aspect <= 0 || w <= 0 || h <= 0) return;
            float ratio = aspect * h / w;
            Matrix m = new Matrix();
            m.setScale(Math.min(1f,ratio),Math.min(1f,1f/ratio),w/2f,h/2f);
            screen.setTransform(m);
        }

        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture image) {
            fail();
            return true;
        }

        @Override public void onSurfaceTextureUpdated(SurfaceTexture image) {
            if (current != this || !player.isPlaying()) return;
            // Require two distinct, advancing frames on this channel's own
            // texture. A prepared decoder or a single still image is insufficient.
            long stamp = image.getTimestamp();
            long prior = previous;
            previous = stamp;
            if (prior == Long.MIN_VALUE || stamp <= prior) return;
            long now = SystemClock.elapsedRealtime();
            if (playing && now-motion >= 500) {
                speed.pauseCatchUp();
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG)) Log.d("OnlyTvTiming","gapMs " + (now-motion));
            }
            motion = now;
            if (!playing) {
                playing = true;
                player.setVolume(1f);
                listener.onPlaying();
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG)) logProgress();
            }
        }

        private void logProgress() {
            if (current != this || !Log.isLoggable("OnlyTvTiming",Log.DEBUG)) return;
            if (NetworkState.injectFailure()) {
                fail(true);
                return;
            }
            VideoSize v = player.getVideoSize();
            Log.d("OnlyTvTiming","video " + v.width + "x" + v.height
                + " offsetMs " + player.getCurrentLiveOffset()
                + " bufferMs " + player.getTotalBufferedDuration()
                + " lastFrameMs " + (SystemClock.elapsedRealtime()-motion)
                + " pace " + speed.rate());
            ui.postDelayed(this::logProgress,3000);
        }

        private void checkProgress() {
            if (current != this) return;
            long elapsed = SystemClock.elapsedRealtime()-motion;
            long remaining = (playing ? STALL_MS : START_MS) - elapsed;
            // A busy decoder can be late even though the first chunk is
            // buffered. Bound this grace by the original clock, never restart
            // it on a repeated callback. Empty streams still fail at 4.4 s.
            if (!playing && remaining <= 0 && elapsed < START_MS + DECODER_GRACE_MS &&
                    (previous != Long.MIN_VALUE || player.getTotalBufferedDuration() >= 350 ||
                        player.getPlaybackState() == Player.STATE_READY)) {
                remaining += DECODER_GRACE_MS;
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                    Log.d("OnlyTvTiming","native decoder grace");
            }
            if (remaining > 0) {
                ui.postDelayed(this::checkProgress,remaining);
                return;
            }
            // A queued texture callback can still deliver a fresh picture.
            // A final player error takes precedence over any pending retry,
            // even when its cleanup is queued behind this timeout.
            long last = motion;
            ui.post(() -> {
                if (current != this || playerError) return;
                if (last != motion) { checkProgress(); return; }
                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                    Log.d("OnlyTvTiming",playing ? "native stalled" : "native startup timeout");
                // Preserve a pending transport error across fallback. A late
                // decoder alone still cannot qualify for network retries.
                int pending = playlist.pendingFailure();
                boolean connection = OpeningPlaylist.connectionError(pending);
                failureStatus = Math.max(0,pending);
                finishFailure(playing && (pending == 0 || connection),connection);
            });
        }

        private void fail() { fail(false); }

        private void fail(boolean temporary) { fail(temporary,false); }

        private void fail(boolean temporary, boolean connection) {
            ui.post(() -> {
                if (current == this) finishFailure(temporary,connection);
            });
        }

        private void finishFailure(boolean temporary, boolean connection) {
            stop();
            listener.onFailed(temporary && playing,connection);
        }

        void close() {
            ui.removeCallbacksAndMessages(null);
            if (playlist != null) playlist.cancel();
            screen.setSurfaceTextureListener(null);
            // Keep the output alive until the decoder stops writing to it.
            try {
                if (player != null) {
                    player.removeListener(this);
                    player.release();
                }
            } finally {
                if (surface != null) surface.release();
                if (picture.getParent() == layer) layer.removeView(picture);
            }
        }
    }
}
