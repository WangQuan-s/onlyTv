package cn.jiankan.livetv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.*;
import android.widget.FrameLayout;
import android.view.View;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Prepare the shared Hunan player without interrupting the current station. */
final class GuidePage {
    private static final String HUNAN_PAGE = "https://www.mgtv.com/live-new?_source_=C";
    private static final long IDLE_MS = 10000;
    // Leave room for the 5.5 s handoff and input debounce before the 24 s media gate.
    private static final long PREVIEW_LIMIT_MS = 16000;
    private final Context context;
    private final FrameLayout layer;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String target, focusedUrl;
    private final Runnable expire = this::clear;
    private Ready pending;

    GuidePage(FrameLayout layer) { this.layer = layer; this.context = layer.getContext(); }

    // All six Hunan channels share one page. Their fragments are local labels.
    private static String document(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0,hash);
    }
    static boolean slow(Channels.Station station) {
        return station.directUrl == null && HUNAN_PAGE.equals(document(station.pages[0]));
    }

    // A confirmed selection may use the same page that the guide prepared.
    // Keep the web page behind the current picture until a video element
    // is created. The media-request gate also covers early downloads.
    void prepare(String url, Runnable release) {
        String page = document(url);
        ui.removeCallbacksAndMessages(null);
        if (!page.equals(target) || (pending != null && (pending.failed ||
                SystemClock.elapsedRealtime()-pending.createdAt >= PREVIEW_LIMIT_MS))) {
            clear();
            target = page;
        }
        try {
            boolean start = pending == null;
            if (start) pending = new Ready(new WebView(context),false);
            pending.confirmed = true;
            if (start) pending.begin(page);
        } catch (RuntimeException | LinkageError unavailable) {
            clear();
            ui.post(release);
            return;
        }
        pending.release = release;
        pending.view.setFocusable(false);
        pending.view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        layer.addView(pending.view,0,new FrameLayout.LayoutParams(-1,-1));
        if (pending.mediaRequested) ui.post(release);
        else pending.checkVideo();
    }

    void focus(String url) {
        String page = document(url);
        if (page.equals(target)) {
            // Moving between rows changes the fragment but not the document.
            // Merely redrawing a row must not keep an idle page alive.
            if (!url.equals(focusedUrl) && pending != null && !pending.confirmed) expireWhenIdle();
            focusedUrl = url;
            return;
        }
        clear();
        if (!HUNAN_PAGE.equals(page)) return;
        target = page;
        focusedUrl = url;
        ui.postDelayed(() -> {
            try {
                pending = new Ready(new WebView(context),true);
                pending.begin(page);
                expireWhenIdle();
            } catch (RuntimeException | LinkageError unavailable) {
                clear();
            }
        },750);
    }
    private void expireWhenIdle() {
        ui.removeCallbacks(expire);
        long age = SystemClock.elapsedRealtime()-pending.createdAt;
        ui.postDelayed(expire,Math.min(IDLE_MS,Math.max(0,PREVIEW_LIMIT_MS-age)));
    }
    void clear() {
        clear(false);
    }
    private void clear(boolean rendererGone) {
        ui.removeCallbacksAndMessages(null);
        target = focusedUrl = null;
        Ready old = pending;
        pending = null;
        if (old != null) {
            old.release = null;
            old.gate.countDown();
            if (old.view.getParent() == layer) layer.removeView(old.view);
            if (!rendererGone) old.view.stopLoading();
            old.view.destroy();
        }
    }
    Ready take(String url) {
        Ready result = null;
        if (document(url).equals(target) && pending != null && !pending.failed) {
            result = pending;
            pending = null;
        }
        clear();
        return result;
    }

    final class Ready extends WebViewClient {
        final WebView view;
        final long createdAt = SystemClock.elapsedRealtime();
        final boolean preloaded;
        final CountDownLatch gate = new CountDownLatch(1);
        volatile boolean active, failed, mediaRequested;
        boolean confirmed;
        Runnable release;
        private void ready() {
            if (pending == this && release != null) release.run();
        }
        private void checkVideo() {
            if (pending != this || release == null || failed) return;
            String probe = "(function(){" +
                "if(!window.__onlyTvQuiet){" +
                "var mute=function(e){var m=e.target;if(m instanceof HTMLMediaElement&&!m.muted)m.muted=true;};" +
                "var events=['play','playing','volumechange'];" +
                "events.forEach(function(e){document.addEventListener(e,mute,true);});" +
                "window.__onlyTvQuiet=function(){events.forEach(function(e){" +
                "document.removeEventListener(e,mute,true);});delete window.__onlyTvQuiet;};}" +
                "var all=document.querySelectorAll('audio,video');" +
                "for(var i=0;i<all.length;i++)if(!all[i].muted)all[i].muted=true;" +
                "return !!document.querySelector('video');})()";
            view.evaluateJavascript(probe, result -> {
                if (pending != this || release == null) return;
                if ("true".equals(result)) ready();
                else ui.postDelayed(this::checkVideo,140);
            });
        }
        Ready(WebView view, boolean preloaded) {
            this.view = view;
            this.preloaded = preloaded;
        }

        @SuppressLint("SetJavaScriptEnabled")
        void begin(String page) {
            WebSettings s = view.getSettings();
            // Browsing cannot autoplay. A confirmed page needs its final
            // playback policy from creation on older TV WebViews.
            s.setMediaPlaybackRequiresUserGesture(!confirmed);
            view.setWebChromeClient(new WebChromeClient());
            s.setAllowFileAccess(false);
            s.setAllowContentAccess(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            s.setBlockNetworkImage(true);
            s.setDomStorageEnabled(true);
            s.setJavaScriptEnabled(true);
            LivePlayer.desktopAgent(s,Uri.parse(page).getHost());
            view.setWebViewClient(this);
            view.loadUrl(page);
        }
        void activate() {
            // The previous player is now stopped. The channel identity probe
            // will unmute only the requested video, never all page audio.
            if (confirmed) view.evaluateJavascript("if(window.__onlyTvQuiet)window.__onlyTvQuiet()",null);
            active = true;
            release = null;
            gate.countDown();
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
            // Defer common media requests until confirmation and release
            // of the previous decoder, off the UI thread.
            Uri u = req.getUrl();
            String path = u.getPath();
            if (active || req.isForMainFrame()) return null;
            if (path != null && "https".equals(u.getScheme()) &&
                    !path.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(m3u8|mpd|ts|m4s|mp4|flv|aac|m4a)(/.*)?")) return null;
            mediaRequested = true;
            ui.post(this::ready);
            try {
                if (gate.await(24,TimeUnit.SECONDS) && active) return null;
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            }
            failed = true;
            return new WebResourceResponse("text/plain","UTF-8",null);
        }
        @Override public void onReceivedError(WebView v, int code, String message, String url) {
            failed = true;
            ui.post(this::ready);
        }
        @Override public void onReceivedHttpError(WebView v, WebResourceRequest req, WebResourceResponse r) {
            if (req.isForMainFrame()) { failed = true; ui.post(this::ready); }
        }
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
            if (pending == this) {
                Runnable retry = release;
                clear(true);
                if (retry != null) ui.post(retry);
            }
            return true;
        }
    }
}
