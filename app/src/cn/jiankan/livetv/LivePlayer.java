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
        long remainingTuneMs();
        void onPlaying(int source);
        void onRestoring();
        void onFailure(boolean engineMissing);
    }
    private final FrameLayout layer;
    private final String probe;
    private final Listener listener;
    private final DirectPlayer direct;
    private final WebFallback fallback = new WebFallback();
    // Retain transport errors across route changes and stop() on timeout.
    // A page that simply loads slowly is not proof of a network outage.
    private boolean connectionLost, rateLimited;
    boolean connectionLost() { return connectionLost; }
    // A reconnect may time out before it gets any response. Silence does not
    // cancel the network failure that interrupted the working programme.
    // Explicit refusals still replace that evidence, and 429 blocks retries.
    private void recordFailure(int status, boolean connection) {
        if (status == 429) rateLimited = true;
        if (status != 0 || connection) connectionLost = connection;
    }
    private boolean tryingWarm;
    private final Runnable warmTimeout = this::retryDirect;
    private boolean nativeActive, holding, retriedDirect;
    private long directSince, heldSince;
    private Transfer transfer;
    private static final long HOLD_MS = 5500;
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
    // Preserve some of the overall tune time for the second web route.
    private static final long EMPTY_PAGE_MS = 8000;
    private static final long BACKUP_WINDOW_MS = 5500;
    // Only retry a same-page switch before the page has attached the new stream.
    private static final long SWITCH_TIMEOUT_MS = 12000;
    private int pendingProbe, pageGeneration;
    private final WebRecovery webRecovery = new WebRecovery();
    boolean automaticRetryBlocked() { return rateLimited || webRecovery.exhausted(); }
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
        if (id != generation || view == null) return;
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
        connectionLost = rateLimited = false;
        webRecovery.reset();
        if (transfer != null && GuidePage.slow(selected)) {
            // The shared document and its original deadline remain valid.
            // Do not commit the previous row during the key-repeat delay.
            transfer.target = null;
            return;
        }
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
                connectionLost = rateLimited = false;
                resetFallback();
                directSince = SystemClock.elapsedRealtime();
                listener.onPlaying(-1);
            }
            @Override public void onFailed(boolean temporary, boolean connection) {
                nativeActive = false;
                if (holding) {
                    holding = false;
                    // Never reconnect the old channel over a pending selection.
                    if (transfer != null) transfer.run();
                    return;
                }
                preview.clear();
                recordFailure(direct.failureStatus(),connection);
                if (connection) fallback.connectionFailed(station.no,SystemClock.elapsedRealtime());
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
    private void cancelPageFetch() {
        if (startingPage != null) {
            startingPage.cancel();
            startingPage = null;
        }
    }
    void stop() {
        ++generation;
        tryingWarm = false;
        if (transfer != null) preview.clear();
        transfer = null;
        holding = false;
        if (nativeActive) direct.stop();
        nativeActive = false;
        pausedAt = 0;
        timer.removeCallbacksAndMessages(null);
        cancelPageFetch();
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
    void resetFallback() { fallback.clear(); }
    // Do not open a cold web page on the strength of failures at other stations.
    boolean preferWarm(Channels.Station selected, int choice) {
        return selected != station && selected.directUrl != null &&
            fallback.active(SystemClock.elapsedRealtime()) &&
            YSP.equals(Uri.parse(selected.pages[choice]).getHost()) && canReuse(selected,choice);
    }
    private void retryDirect() {
        if (!tryingWarm) return;
        timing("warm to direct " + station.no);
        resetFallback();
        stop();
        // Remain in the current activity's original 20 s tune window.
        tune(station,first,null);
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
    // A confirmed handoff owns one Mango page, even if the viewer changes
    // rows while it loads. A null target means the final input is pending.
    private final class Transfer implements Runnable {
        Channels.Station target;
        int choice;
        boolean ready;
        long endedAt;

        Transfer(Channels.Station target, int choice) {
            this.target = target;
            this.choice = choice;
        }
        @Override public void run() {
            if (transfer != this) return;
            ready = true;
            long now = SystemClock.elapsedRealtime();
            if (target == null) {
                if (endedAt == 0 && (!nativeActive || now-heldSince >= HOLD_MS)) {
                    // The old picture was lost or reached its limit before
                    // key-up. Keep the page gated until the final tune().
                    endedAt = now;
                    holding = false;
                    if (nativeActive) direct.stop();
                    nativeActive = false;
                    listener.onLoading(0,false);
                }
                return;
            }
            timing("hold end " + target.no + " atMs " + (endedAt == 0 ? now : endedAt));
            transfer = null; // stop() must leave the prepared page for launch().
            stop();
            tune(target,choice,null);
        }
    }
    void tune(Channels.Station selected, int preferred, OpeningPlaylist opening) {
        int choice = Channels.wrap(preferred,selected.pages.length);
        if (opening != null && (holding || !opening.matches(selected.directUrl))) {
            opening.cancel();
            opening = null;
        }
        if (transfer != null && GuidePage.slow(selected)) {
            transfer.target = selected;
            transfer.choice = choice;
            timing("hold retarget " + selected.no);
            if (transfer.ready) transfer.run();
            return;
        }
        if (holding && selected == station) {
            holding = false;
            preview.clear();
            timing("hold cancel " + station.no);
            listener.onPlaying(-1);
            return;
        }
        if (holding) {
            heldSince = SystemClock.elapsedRealtime();
            timing("hold start " + selected.no);
            transfer = new Transfer(selected,choice);
            timer.postDelayed(transfer,HOLD_MS);
            preview.prepare(selected.pages[choice], transfer);
            return;
        }
        boolean keep = canReuse(selected,choice);
        boolean resumeBackup = keep && selected == station && choice == source;
        tryingWarm = keep && preferWarm(selected,choice);
        if (!keep) stop();
        station = selected;
        first = choice;
        attempt = 0;
        reconnected = false;
        retryStartup = false;
        if (station.directUrl != null && !resumeBackup && !tryingWarm) {
            preview.clear();
            if (keep) stop();
            playing = false;
            retriedDirect = false;
            nativeActive = true;
            direct.start(station,opening,false);
        } else {
            if (opening != null) opening.cancel();
            if (tryingWarm) {
                timing("prefer warm " + selected.no);
                timer.postDelayed(warmTimeout,5000);
            }
            launch(keep);
        }
    }
    private void next() {
        if (tryingWarm) { retryDirect(); return; }
        stop();
        if (playing) {
            webRecovery.interrupted();
            if (webRecovery.exhausted()) {
                trace("reconnect limit");
                listener.onFailure(false);
                return;
            }
        }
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
        pageGeneration = id;
        cancelPageFetch();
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
        trace(ready != null ? "prepared" : keep ? "reuse" : "open");
        if (!keep && MANGO.equals(host))
            timing("mango preheat " + station.no + (ready != null && ready.preloaded ? " hit" : " miss"));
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
        webRecovery.newPage();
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
            private void pageError(WebView w, int code) {
                if (id != generation || view != w) return;
                recordFailure(0,code == ERROR_HOST_LOOKUP || code == ERROR_CONNECT ||
                    code == ERROR_TIMEOUT || code == ERROR_IO);
                failed(id);
            }
            @Override public void onReceivedError(WebView w, int code, String message, String link) {
                if (Build.VERSION.SDK_INT < 23) pageError(w,code);
            }
            @Override public void onReceivedError(WebView w, WebResourceRequest req, WebResourceError error) {
                if (req.isForMainFrame()) pageError(w,error.getErrorCode());
            }
            @Override public void onReceivedHttpError(WebView w, WebResourceRequest req, WebResourceResponse response) {
                if (id != generation || view != w || !req.isForMainFrame()) return;
                int code = response.getStatusCode();
                if (code < 400) return;
                recordFailure(code,code == 408 || code == 500 || code == 502 || code == 503 || code == 504);
                failed(id);
            }
            @Override public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail detail) {
                if (view == w) {
                    // A reused view can receive the former client's callback.
                    // The renderer belongs to the view, not the old row.
                    int owner = pageGeneration;
                    timer.removeCallbacksAndMessages(null);
                    cancelPageFetch();
                    layer.removeView(w);
                    view = null;
                    w.destroy();
                    timer.post(() -> { if (owner == generation) next(); });
                }
                return true;
            }
        });
        if (ready != null) ready.activate();
        else if (!keep) view.loadUrl(url);
        // The preparation phase is part of the original startup budget.
        lastMotion = ready != null && ready.confirmed ? heldSince : SystemClock.elapsedRealtime();
        // A prepared or reused document can already accept the first probe.
        timer.postDelayed(tick,keep || ready != null ? 0 : 150);
    }
    private void reopen(int id) {
        timer.post(() -> {
            if (generation == id && view != null) {
                if (tryingWarm) { retryDirect(); return; }
                stop();
                launch(false);
            }
        });
    }
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (view == null) return;
            long now = SystemClock.elapsedRealtime();
            // Even the HD route must allow the frame counter its full
            // confirmation window. A completely silent page is still bounded.
            long stallLimit = autoHd && !webRecovery.checkingFrames() ? 8000 : STALL_TIMEOUT_MS;
            // Give an attached decoder time to render. Don't wait out an
            // empty HD page when CCTV-1 has an independent backup.
            // The activity owns the overall deadline. These shorter limits
            // only decide when to try another route within that deadline.
            long startLimit = Long.MAX_VALUE;
            boolean dual = station.no == 1 && station.pages.length > 1;
            // The direct attempt and both pages share one activity deadline.
            // Finding a source is not proof that it can produce frames. Give
            // the first page a fair try, but leave a usable second attempt.
            if (!playing && !tryingWarm && attempt == 0 && station.pages.length > 1 &&
                    now-selectionStart >= 5000 && (!sawFrame || now-lastMotion >= 1800)) {
                long remaining = listener.remainingTuneMs();
                if (remaining > 0 && remaining <= BACKUP_WINDOW_MS) {
                    trace("reserve backup");
                    next();
                    return;
                }
            }
            if (station.no == 43 && retryStartup && !attached) startLimit = 10000;
            if (dual) {
                if (attempt == 0) startLimit = attached ? 18000 : pageReady ? 15500 : 10500;
                else if (retryStartup && attempt == 1 && !attached) startLimit = 16000;
                if (sawFrame) startLimit = 5000;
            } else if (attempt == 0 && station.pages.length > 1 && !attached) {
                startLimit = EMPTY_PAGE_MS;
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
                    if ((playing || t >= 0) && webRecovery.frozen(t,lastTime,SystemClock.elapsedRealtime())) {
                        trace(t == -14 ? "video frames stalled" : "confirmed stall");
                        failed(id);
                        return;
                    }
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
                    if (playing && (t == -12 || t == -13)) {
                        if (t == -13) recordFailure(0,true);
                        trace(t == -13 ? "media network error" : "ended or failed");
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
                                timer.removeCallbacks(warmTimeout);
                                tryingWarm = false;
                                playing = true;
                                fromGuide = false;
                                retryStartup = false;
                                inPage = false;
                                began = lastMotion;
                                connectionLost = rateLimited = false;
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
