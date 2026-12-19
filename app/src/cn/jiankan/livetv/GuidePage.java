package cn.jiankan.livetv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** While the guide is open, prepare only the highlighted site's public UI. */
final class GuidePage {
    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String target;
    private Ready pending;

    GuidePage(Context context) { this.context = context; }

    // All six Hunan channels share one page. Their fragments are local labels.
    private static String document(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0,hash);
    }
    void focus(String url) {
        String page = document(url);
        if (page.equals(target)) return;
        clear();
        if (!page.equals("https://www.mgtv.com/live-new?_source_=C")) return;
        target = page;
        ui.postDelayed(() -> {
            try {
                pending = new Ready(new WebView(context));
                pending.begin(page);
                ui.postDelayed(this::clear,10000);
            } catch (RuntimeException | LinkageError unavailable) {
                clear();
            }
        },220);
    }
    void clear() {
        ui.removeCallbacksAndMessages(null);
        target = null;
        Ready old = pending;
        pending = null;
        if (old != null) {
            old.gate.countDown();
            old.view.stopLoading();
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
        final CountDownLatch gate = new CountDownLatch(1);
        volatile boolean active, failed;
        Ready(WebView view) { this.view = view; }

        @SuppressLint("SetJavaScriptEnabled")
        void begin(String page) {
            WebSettings s = view.getSettings();
            s.setMediaPlaybackRequiresUserGesture(true);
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
            active = true;
            gate.countDown();
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
            // Allow the site to populate the guide. Defer common media
            // requests until confirmation, off the UI thread.
            Uri u = req.getUrl();
            String path = u.getPath();
            if (active || req.isForMainFrame()) return null;
            if (path != null && "https".equals(u.getScheme()) &&
                    !path.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(m3u8|mpd|ts|m4s|mp4|flv|aac|m4a)(/.*)?")) return null;
            try {
                if (gate.await(12,TimeUnit.SECONDS) && active) return null;
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            }
            failed = true;
            return new WebResourceResponse("text/plain","UTF-8",null);
        }
        @Override public void onReceivedError(WebView v, int code, String message, String url) {
            failed = true;
        }
        @Override public void onReceivedHttpError(WebView v, WebResourceRequest req, WebResourceResponse r) {
            if (req.isForMainFrame()) failed = true;
        }
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
            if (pending == this) clear();
            return true;
        }
    }
}
