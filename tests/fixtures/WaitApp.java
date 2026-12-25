package cn.jiankan.livetv;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.FrameLayout;

/** Only used by tv_wait.py's separate, network-free Android application. */
public final class WaitApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // IDs are the historical zero-based channel numbers, not row indices.
        getSharedPreferences("channels", MODE_PRIVATE).edit().clear()
            .putInt("last", 1).putString("recent", "1,20").apply();
    }

    static void mark(String event, int number) {
        Log.i("OnlyTvWait", event + " " + number + " " + SystemClock.elapsedRealtime());
    }

    static void stall(WebView view, String url, int number) {
        mark("web", number);
        // A loaded document with neither a player nor an explicit error.
        // Keep the real origin checks and JS probe, but skip preconnect hints.
        view.loadDataWithBaseURL(url, "<html><head><script>window.__onlyTvWarm=true</script>"
            + "</head><body></body></html>", "text/html", "UTF-8", null);
    }

    private static String previous;
    static void frame(Guide guide, Channels list) {
        int number = list.at(list.current).no;
        String state;
        if (guide.mode == Guide.PLAYING) state = "shown";
        else if (guide.mode == Guide.ERROR) state = "error";
        else if (guide.mode == Guide.LOADING && guide.backChannel() >= 0) {
            state = "offer";
            number = list.at(guide.backChannel()).no;
        } else state = "waiting";
        String key = state + number;
        if (!key.equals(previous)) mark(state, number);
        previous = key;
    }
}

// Simulate a native failure after a short delay. Back and channel changes
// go through the real activity, player selection, callbacks and guide.
final class DirectPlayer {
    interface Listener { void onPlaying(); void onFailed(boolean temporary,boolean connection); }
    private final Listener listener;
    private final Handler ui = new Handler(android.os.Looper.getMainLooper());
    private boolean playing;

    DirectPlayer(FrameLayout layer, Listener listener) { this.listener = listener; }
    void start(Channels.Station station, OpeningPlaylist opening, boolean restoring) {
        stop();
        WaitApp.mark("start", station.no);
        if (station.no == 2) ui.postDelayed(() -> listener.onFailed(false,true), 1400);
        else ui.postDelayed(() -> { playing = true; listener.onPlaying(); }, 150);
    }
    void stop() { ui.removeCallbacksAndMessages(null); playing = false; }
    boolean hasPicture() { return playing; }
    int failureStatus() { return 0; }
    boolean keepPicture(long ms) { return false; }
}

final class NetworkState {
    static boolean offline(Context ignored) { return false; }
}

final class OpeningPlaylist {
    private final String url;
    OpeningPlaylist(String url) { this.url = url; }
    boolean matches(String candidate) { return url.equals(candidate); }
    void cancel() {}
}

final class TvPage {
    static TvPage begin(String url, String agent) { return null; }
    WebResourceResponse response() { return null; }
    void cancel() {}
}
