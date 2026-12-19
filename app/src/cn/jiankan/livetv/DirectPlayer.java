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
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;

/** One player at a time. All state transitions are serialized on the UI thread. */
final class DirectPlayer {
    interface Listener {
        void onPlaying();
        void onFailed();
    }

    private static final long START_MS = 4400;
    private static final long STALL_MS = 7000;
    private final FrameLayout layer;
    private final Listener listener;
    private Session current;

    DirectPlayer(FrameLayout layer, Listener listener) {
        this.layer = layer;
        this.listener = listener;
    }

    void start(Channels.Station station) {
        stop();
        Session session = new Session();
        current = session;
        try {
            session.begin(station);
        } catch (RuntimeException | LinkageError unavailable) {
            session.fail();
        }
    }

    void stop() {
        Session old = current;
        current = null;
        if (old != null) old.close();
    }

    private final class Session implements TextureView.SurfaceTextureListener, Player.Listener {
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final TextureView screen = new TextureView(layer.getContext());
        private long motion = SystemClock.elapsedRealtime();
        private long previous = Long.MIN_VALUE;
        private boolean playing;
        private float aspect;
        private ExoPlayer player;
        private Surface surface;

        void begin(Channels.Station station) {
            ui.postDelayed(this::checkProgress, START_MS);
            screen.setOpaque(false);
            screen.setSurfaceTextureListener(this);
            layer.addView(screen, new FrameLayout.LayoutParams(-1,-1));
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(2300).setReadTimeoutMs(3200);
            player = new ExoPlayer.Builder(layer.getContext())
                .setRenderersFactory(new DefaultRenderersFactory(layer.getContext())
                    .setEnableDecoderFallback(true))
                .setLoadControl(new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(3000,18000,350,1200)
                    .setPrioritizeTimeOverSizeThresholds(true).build())
                .build();
            player.addListener(this);
            player.setVolume(0f);
            // These stations publish complete ~10s segments. Stay near the last
            // available one, leaving room to reload the playlist between segments.
            MediaItem item = new MediaItem.Builder()
                .setUri(station.directUrl).setMimeType(MimeTypes.APPLICATION_M3U8)
                .setLiveConfiguration(new MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(16000).setMinPlaybackSpeed(1f)
                    .setMaxPlaybackSpeed(1.03f).build()).build();
            MediaSource source = new HlsMediaSource.Factory(http).createMediaSource(item);
            player.setMediaSource(station.no == 1 ? new LiveWindowSource(source) : source);
            player.prepare();
            player.play();
        }

        @Override public void onPlayerError(PlaybackException error) { fail(); }
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_ENDED) fail();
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
            if (playing && now-motion >= 500 && Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                Log.d("OnlyTvTiming","gapMs " + (now-motion));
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
            VideoSize v = player.getVideoSize();
            Log.d("OnlyTvTiming","video " + v.width + "x" + v.height
                + " offsetMs " + player.getCurrentLiveOffset()
                + " bufferMs " + player.getTotalBufferedDuration()
                + " lastFrameMs " + (SystemClock.elapsedRealtime()-motion));
            ui.postDelayed(this::logProgress,3000);
        }

        private void checkProgress() {
            if (current != this) return;
            long remaining = (playing ? STALL_MS : START_MS) - (SystemClock.elapsedRealtime()-motion);
            if (remaining <= 0) fail();
            else ui.postDelayed(this::checkProgress,remaining);
        }

        private void fail() {
            ui.post(() -> {
                if (current != this) return;
                stop();
                listener.onFailed();
            });
        }

        void close() {
            ui.removeCallbacksAndMessages(null);
            screen.setSurfaceTextureListener(null);
            // Keep the output alive until the decoder stops writing to it.
            try {
                if (player != null) {
                    player.removeListener(this);
                    player.release();
                }
            } finally {
                if (surface != null) surface.release();
                if (screen.getParent() == layer) layer.removeView(screen);
            }
        }
    }
}
