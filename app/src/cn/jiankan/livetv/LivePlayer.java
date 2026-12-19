package cn.jiankan.livetv;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.view.View;
import android.webkit.*;
import android.widget.FrameLayout;
import java.util.regex.*;

final class LivePlayer {
    interface Listener {
        void onLoading(int source, boolean backup);
        void onPlaying(int source);
        void onRestoring();
        void onFailure(boolean engineMissing);
    }
    private final FrameLayout layer;
    private final String probe;
    private final Listener listener;
    private final DirectPlayer direct;
    private boolean nativeActive, holding, retriedDirect;
    private long directSince, heldSince;
    private Runnable transfer;
    private static final long STABLE_MS = 120000;
    private static void timing(String message) {
        if (Log.isLoggable("OnlyTvTiming",Log.DEBUG)) Log.d("OnlyTvTiming",message);
    }
    boolean hasNativePicture() { return nativeActive && direct.hasPicture(); }
    boolean holding() { return holding; }
    boolean keepPicture(long offlineMs) { return nativeActive && direct.keepPicture(offlineMs); }

    private final Handler timer = new Handler(Looper.getMainLooper());
    private WebView view;
    private final GuidePage preview;
    private TvPage startingPage;
    private Channels.Station station;
    private int first, attempt, source, generation, errors;
    private long lastTime, lastMotion, began;
    private boolean playing, reconnected;
    private static final long START_TIMEOUT_MS = 40000;
    // Only retry a same-page switch before the page has attached the new stream.
    private static final long SWITCH_TIMEOUT_MS = 12000;
    private int pendingProbe;
    private static final long STALL_TIMEOUT_MS = 17000;
    private String installProbe, checkPage, monitorPage;
    private boolean probeReady, sawFrame;
    private boolean inPage, autoHd, pageReady, attached, retryStartup, fromGuide;
    private long selectionStart;
    private static final String YSP = "www.yangshipin.cn";
    private static final String MANGO = "www.mgtv.com";
    private static final String CCTV = "tv.cctv.com";
    private static final String SHANXI = "www.sxrtv.com";
    private static final String TIMING = "OnlyTvTiming";
    private void trace(String phase) {
        if (Log.isLoggable(TIMING,Log.DEBUG))
            Log.d(TIMING,"page " + station.no + " " + source + " " + phase + " "
                + (SystemClock.elapsedRealtime()-selectionStart));
    }
    private static final long PAUSE_LIMIT_MS = 12000;
    private long pausedAt;

    // Keep only an already verified player for brief trips to the TV home
    // screen. Explicit exit, a slow return or an unfinished tune starts fresh.
    void background() {
        if (view == null || !canReuse(station,source)) {
            stop();
            return;
        }
        final int id = ++generation;
        timer.removeCallbacksAndMessages(null);
        pausedAt = SystemClock.elapsedRealtime();
        view.evaluateJavascript("window.__jkSwitch && window.__jkSwitch.suspend && window.__jkSwitch.suspend()",r -> {
            if (id == generation && pausedAt != 0 && !"true".equals(r)) stop();
        });
        view.onPause();
        timer.postDelayed(this::stop,PAUSE_LIMIT_MS);
    }
    void foreground() {
        if (pausedAt == 0) return;
        if (view == null || SystemClock.elapsedRealtime()-pausedAt >= PAUSE_LIMIT_MS) {
            stop();
            return;
        }
        pausedAt = 0;
        timer.removeCallbacksAndMessages(null);
        view.onResume();
        view.evaluateJavascript("window.__jkSwitch && window.__jkSwitch.resume && window.__jkSwitch.resume()",null);
    }

    // Invalidate outstanding callbacks immediately, but keep an active TV page
    // through the short D-pad repeat window. Never keep two players running.
    void prepare(Channels.Station selected) {
        ++generation;
        timer.removeCallbacksAndMessages(null);
        // Keep a working channel during web page preparation only. It is
        // released before we allow the next player to fetch video.
        if (transfer != null) preview.clear();
        transfer = null;
        holding = hasNativePicture() && (selected == station || GuidePage.slow(selected));
        if (nativeActive && !holding) stop();
        if (view == null) return;
        String host = Uri.parse(station.pages[source]).getHost();
        if (!playing || (!YSP.equals(host) && !MANGO.equals(host) && !CCTV.equals(host))) {
            stop();
            return;
        }
        view.evaluateJavascript("(function(){var s=window.__jkSwitch; if(s && s.release)s.release();" +
            "document.querySelectorAll('video').forEach(function(v){v.muted=true;});})()",null);
    }
    private static String channelLabel(Channels.Station item) {
        if (item.no == 18) return "CCTV5+";
        if (item.no <= 17) return "CCTV"+item.no;
        return "东南卫视".equals(item.name) ? "福建东南卫视" : item.name;
    }

    private static final String DESKTOP =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/";

    LivePlayer(FrameLayout layer, String probe, Listener listener) {
        this.layer = layer;
        this.probe = probe;
        this.listener = listener;
        preview = new GuidePage(layer);
        direct = new DirectPlayer(layer, new DirectPlayer.Listener() {
            @Override public void onPlaying() {
                directSince = SystemClock.elapsedRealtime();
                listener.onPlaying(-1);
            }
            @Override public void onFailed(boolean temporary) {
                nativeActive = false;
                if (holding) {
                    holding = false;
                    // Never reconnect the old channel over a pending selection.
                    if (transfer != null) transfer.run();
                    return;
                }
                preview.clear();
                if (temporary && (!retriedDirect || SystemClock.elapsedRealtime()-directSince >= STABLE_MS)) {
                    retriedDirect = true;
                    nativeActive = true;
                    timing("native reconnect " + station.no);
                    listener.onRestoring();
                    direct.start(station,null,true);
                    return;
                }
                launch(false);
            }
        });
    }
    void stop() {
        ++generation;
        if (transfer != null) preview.clear();
        transfer = null;
        holding = false;
        if (nativeActive) direct.stop();
        nativeActive = false;
        pausedAt = 0;
        timer.removeCallbacksAndMessages(null);
        if (startingPage != null) {
            startingPage.cancel();
            startingPage = null;
        }
        WebView old = view;
        view = null;
        if (old != null) {
            layer.removeView(old);
            old.stopLoading();
            old.onPause();
            old.destroy();
        }
    }
    private boolean canReuse(Channels.Station selected, int choice) {
        if (!playing || view == null) return false;
        Uri target = Uri.parse(selected.pages[choice]);
        String host = target.getHost();
        String page = view.getUrl();
        // CCTV has a separate page for each station. Only a return to the
        // exact same document can preserve its player.
        if (CCTV.equals(host)) return selected == station && choice == source &&
            selected.pages[choice].equals(page);
        // A quick down/up during key debounce may land back on the same
        // station. Recheck its identity and progress without reloading it.
        return page != null &&
            (YSP.equals(host) || MANGO.equals(host)) && allowed(page, host) &&
            target.getPath().equals(Uri.parse(page).getPath()) &&
            host.equals(Uri.parse(station.pages[source]).getHost());
    }
    boolean hasWarmHd(Channels.Station selected) {
        int hd = selected.preferredPage(0,false);
        return selected.isHdPage(hd) && canReuse(selected,hd);
    }
    void browse(Channels.Station item) {
        if (transfer != null) return; // Closing the menu must not abort a confirmed selection.
        // Prepare Mango only while browsing its group from a native channel.
        if (!nativeActive || item == null || item.directUrl != null) {
            preview.clear();
            return;
        }
        preview.focus(item.pages[0]);
    }
    void tune(Channels.Station selected, int preferred, OpeningPlaylist opening) {
        int choice = Channels.wrap(preferred,selected.pages.length);
        if (opening != null && (holding || !opening.matches(selected.directUrl))) {
            opening.cancel();
            opening = null;
        }
        if (holding && selected == station) {
            holding = false;
            preview.clear();
            timing("hold cancel " + station.no);
            listener.onPlaying(-1);
            return;
        }
        if (holding) {
            final int id = generation;
            heldSince = SystemClock.elapsedRealtime();
            timing("hold start " + selected.no);
            transfer = () -> {
                if (id != generation || transfer == null) return;
                timing("hold end " + selected.no);
                transfer = null;
                stop();
                tune(selected,choice,null);
            };
            timer.postDelayed(transfer,5500);
            preview.prepare(selected.pages[choice], transfer);
            return;
        }
        boolean keep = canReuse(selected,choice);
        boolean resumeBackup = keep && selected == station && choice == source;
        if (!keep) stop();
        station = selected;
        first = choice;
        attempt = 0;
        reconnected = false;
        retryStartup = false;
        if (station.directUrl != null && !resumeBackup) {
            preview.clear();
            if (keep) stop();
            playing = false;
            retriedDirect = false;
            nativeActive = true;
            direct.start(station,opening,false);
        } else {
            if (opening != null) opening.cancel();
            launch(keep);
        }
    }
    private void next() {
        stop();
        // A stalled primary stream can accumulate a large broadcast delay.
        // On CCTV-1 try the independent player before retrying the same page.
        if (playing && station.no == 1 && station.pages.length > 1 &&
                attempt == 0 && !reconnected) {
            reconnected = true;
            first = source;
            attempt = 1;
            launch(false);
            return;
        }
        // Allow one reconnect after playback. Reset the allowance only after stable playback.
        if (playing && (!reconnected || SystemClock.elapsedRealtime()-began > 120000)) {
            reconnected = true;
            first = source;
            attempt = 0;
            launch(false);
            return;
        }
        ++attempt;
        if (attempt < station.pages.length) {
            launch(false);
        } else if (retryStartup && attempt == station.pages.length && !playing) {
            // After an early timeout and a failed backup, try the original
            // player once with regular page loading and a longer deadline.
            retryStartup = false;
            launch(false);
        } else listener.onFailure(false);
    }
    private void failed(int id) {
        timer.post(() -> { if (generation == id && view != null) next(); });
    }
    private static boolean allowed(String url, String host) {
        Uri parsed = Uri.parse(url);
        return "https".equalsIgnoreCase(parsed.getScheme()) && host.equalsIgnoreCase(parsed.getHost());
    }
    @SuppressLint("SetJavaScriptEnabled")
    private void launch(boolean keep) {
        final int id = ++generation;
        source = (first + attempt) % station.pages.length;
        String url = station.pages[source];
        final Uri entry = Uri.parse(url);
        final String host = entry.getHost();
        GuidePage.Ready ready = keep ? null : preview.take(url);
        final TvPage startup = ready == null && !keep && YSP.equals(host) && attempt < station.pages.length
            ? TvPage.begin(url, DESKTOP + "120.0.0.0 Safari/537.36") : null;
        startingPage = startup;
        inPage = keep;
        fromGuide = ready != null && !ready.confirmed;
        autoHd = station.no == 1 && station.isHdPage(source) && station.pages.length > 1 && attempt == 0;
        selectionStart = SystemClock.elapsedRealtime();
        trace(fromGuide ? "prepared" : keep ? "reuse" : "open");
        if (SHANXI.equals(host) && attempt == 0) retryStartup = true;
        String pid = entry.getQueryParameter("pid");
        String task = "{id:" + id + ",fast:" + keep +
            ",autoHd:" + autoHd +
            ",host:" + org.json.JSONObject.quote(host) +
            ",pid:" + org.json.JSONObject.quote(pid == null ? "" : pid) +
            ",name:" + org.json.JSONObject.quote(channelLabel(station));
        String guard = "";
        if (CCTV.equals(host)) {
            String prefix = entry.getPath().replace("m/index.shtml","");
            guard = "location.pathname.indexOf(" + org.json.JSONObject.quote(prefix) + ") !== 0 ? -1 : ";
        }
        // Send the full script once per document. A navigation clears the
        // window, in which case the small call asks us to install it again.
        probeReady = false;
        String call = guard + "typeof window.__onlyTvProbe !== 'function' ? -9 : window.__onlyTvProbe(" + task;
        checkPage = call + ",playing:false,confirm:true})";
        installProbe = "window.__onlyTvProbe=" + probe.trim() + "; " + checkPage;
        // A live adjustment can move the clock. Only enable it after two
        // naturally advancing samples confirmed the new channel is playing.
        monitorPage = call + ",playing:true})";
        listener.onLoading(source,station.directUrl != null || attempt != 0);
        playing = false;
        pageReady = false;
        attached = false;
        sawFrame = false;
        lastTime = -1;
        errors = 0;
        if (!keep) {
            try {
                view = ready != null ? ready.view : new WebView(layer.getContext());
            } catch (RuntimeException | LinkageError missing) {
                stop();
                listener.onFailure(true);
                return;
            }
            view.setBackgroundColor(Color.BLACK);
            view.setFocusable(false);
            view.setVerticalScrollBarEnabled(false);
            view.setHorizontalScrollBarEnabled(false);
            view.setOverScrollMode(View.OVER_SCROLL_NEVER);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            WebSettings s = view.getSettings();
            s.setJavaScriptEnabled(true);
            // Channel logos and page thumbnails compete with startup requests.
            if ((YSP.equals(host) || CCTV.equals(host) || MANGO.equals(host) || SHANXI.equals(host))
                    && attempt < station.pages.length) s.setBlockNetworkImage(true);
            s.setDomStorageEnabled(true);
            s.setMediaPlaybackRequiresUserGesture(false);
            s.setAllowFileAccess(false);
            s.setAllowContentAccess(false);
            s.setJavaScriptCanOpenWindowsAutomatically(false);
            s.setSupportMultipleWindows(false);
            s.setSupportZoom(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            s.setUseWideViewPort(false);
            s.setLoadWithOverviewMode(false);
            if (ready == null) desktopAgent(s,host);
            view.setWebChromeClient(new WebChromeClient());
            if (view.getParent() == null) layer.addView(view,new FrameLayout.LayoutParams(-1,-1));
        }
        // The opaque loading guide covers the page until frames advance.
        // Keep the underlying WebView drawable while the decoder starts.
        view.setWebViewClient(new WebViewClient() {
            @Override public void onPageCommitVisible(WebView w, String link) {
                if (id == generation && view == w) trace("document");
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest req) {
                if (startup != null && req.isForMainFrame() && "GET".equals(req.getMethod()) &&
                        url.equals(req.getUrl().toString())) return startup.response();
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView w, String link) {
                return !allowed(link,host);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                if (!request.isForMainFrame()) return !"https".equals(request.getUrl().getScheme());
                return !allowed(request.getUrl().toString(),host);
            }
            @Override public void onReceivedError(WebView w, int code, String message, String link) {
                if (Build.VERSION.SDK_INT < 23) failed(id);
            }
            @Override public void onReceivedError(WebView w, WebResourceRequest req, WebResourceError error) {
                if (req.isForMainFrame()) failed(id);
            }
            @Override public void onReceivedHttpError(WebView w, WebResourceRequest req, WebResourceResponse response) {
                if (req.isForMainFrame() && response.getStatusCode() >= 400) failed(id);
            }
            @Override public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail detail) {
                if (view == w) {
                    timer.removeCallbacksAndMessages(null);
                    layer.removeView(w);
                    view = null;
                    w.destroy();
                    timer.post(() -> { if (id == generation) next(); });
                }
                return true;
            }
        });
        if (ready != null) ready.activate();
        else if (!keep) view.loadUrl(url);
        // The preparation phase is part of the original startup budget.
        lastMotion = ready != null && ready.confirmed ? heldSince : SystemClock.elapsedRealtime();
        timer.postDelayed(tick,keep ? 0 : 150);
    }
    private void reopen(int id) {
        timer.post(() -> {
            if (generation == id && view != null) {
                stop();
                launch(false);
            }
        });
    }
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (view == null) return;
            long now = SystemClock.elapsedRealtime();
            long stallLimit = autoHd ? 8000 : STALL_TIMEOUT_MS;
            // Give an attached decoder time to render. Don't wait out an
            // empty HD page when CCTV-1 has an independent backup.
            long startLimit = START_TIMEOUT_MS;
            boolean dual = station.no == 1 && station.pages.length > 1;
            if (station.no == 43 && retryStartup && !attached) startLimit = 10000;
            if (dual) {
                if (attempt == 0) startLimit = attached ? 18000 : pageReady ? 15500 : 10500;
                else if (retryStartup && attempt == 1) startLimit = attached ? 24000 : 16000;
                if (sawFrame) startLimit = 5000;
            }
            long limit = playing ? stallLimit : inPage || fromGuide ? SWITCH_TIMEOUT_MS : startLimit;
            if (now-lastMotion > limit) {
                if (inPage || (fromGuide && !playing)) reopen(generation);
                else {
                    if (!playing && dual && attempt == 0)
                        retryStartup = true;
                    next();
                }
                return;
            }
            // A slow TV may stall in WebView for seconds. Keep the watchdog alive
            // but never queue an entire backlog of JavaScript while it is busy.
            final int id = generation;
            timer.postDelayed(this,playing ? 2500 : (sawFrame ? 75 : 140));
            if (pendingProbe == id) return;
            pendingProbe = id;
            view.evaluateJavascript(!probeReady ? installProbe : playing ? monitorPage : checkPage, result -> {
                if (id != generation || view == null) return;
                pendingProbe = 0;
                if (result == null) return;
                try {
                    long t = Long.parseLong(result);
                    probeReady = t != -9;
                    if (!probeReady) return;
                    if (t == -8 && dual && !playing) {
                        if (attempt == 1 && station.isHdPage(first)) retryStartup = true;
                        failed(id);
                        return;
                    }
                    if (t == -7 && !pageReady) {
                        pageReady = true;
                        trace("matched");
                    }
                    if (t == -6 && playing && autoHd) {
                        failed(id);
                        return;
                    }
                    // The new row is selected and its player has a media source.
                    // Keep buffering normally instead of restarting a slow decoder.
                    if (t == -5 || t == -10 || t >= 0) {
                        if (!attached) trace("attached");
                        attached = true;
                        inPage = false;
                        fromGuide = false;
                    }
                    if (inPage && (t == -4 ||
                            (t == -3 && SystemClock.elapsedRealtime()-selectionStart > 4500))) {
                        reopen(id);
                        return;
                    }
                    errors = t == -2 ? errors+1 : 0;
                    // The web player may replace its video element or recover
                    // between polls. Let it try before rebuilding the page.
                    if (playing && t == -11) {
                        timer.removeCallbacks(this);
                        timer.postDelayed(this,1000);
                        return;
                    }
                    if (playing && t == -12) {
                        trace("ended or failed");
                        failed(id);
                        return;
                    }
                    if (errors >= 4) {
                        if (inPage && !playing) reopen(id); else failed(id);
                        return;
                    }
                    if (t == -10 && !sawFrame) {
                        // Give one grace period to a decoder that just started.
                        sawFrame = true;
                        trace("frame");
                        lastMotion = SystemClock.elapsedRealtime();
                        timer.removeCallbacks(this);
                        timer.postDelayed(this,75);
                    }
                    if (t >= 0) {
                        // The startup probe already saw two advancing samples
                        // on the same video with no intervening seek or stall.
                        if (!playing || t > lastTime) {
                            lastMotion = SystemClock.elapsedRealtime();
                            if (!playing) {
                                playing = true;
                                fromGuide = false;
                                retryStartup = false;
                                inPage = false;
                                began = lastMotion;
                                listener.onPlaying(source);
                            }
                        }
                        lastTime = t;
                    }
                } catch (NumberFormatException ignored) { /* page not ready */ }
            });
        }
    };
    static void desktopAgent(WebSettings settings, String host) {
        String ua = settings.getUserAgentString();
        if (!CCTV.equals(host)) {
            Matcher chrome = Pattern.compile("Chrome/([0-9.]+)").matcher(ua);
            settings.setUserAgentString(DESKTOP + (chrome.find() ? chrome.group(1) : "100.0.0.0") + " Safari/537.36");
        } else if (!ua.contains("Mobile")) settings.setUserAgentString(ua + " Mobile");
    }
}
