package cn.jiankan.livetv;

import android.webkit.WebResourceResponse;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;

/** Prepare the public TV shell while WebView starts. No media or API responses. */
final class TvPage {
    private final FutureTask<WebResourceResponse> task;
    private final AtomicBoolean taken = new AtomicBoolean();

    static TvPage begin(String url,String agent) {
        if (!url.matches("https://www\\.yangshipin\\.cn/tv/home\\?pid=[0-9]+")) return null;
        return new TvPage(url,agent);
    }
    private TvPage(String url,String agent) {
        task = new FutureTask<>(() -> fetch(url,agent));
        try { EXECUTOR.execute(task); }
        catch (RejectedExecutionException busy) { task.cancel(false); }
    }
    // Never queue obsolete page fetches behind blocked sockets. A saturated
    // preloader simply lets WebView fetch the document itself.
    private static final ExecutorService EXECUTOR = new ThreadPoolExecutor(
        0,2,15,TimeUnit.SECONDS,new SynchronousQueue<Runnable>());
    WebResourceResponse response() {
        if (!taken.compareAndSet(false,true)) return null;
        try {
            return task.get(950,TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            return null;
        } catch (CancellationException | TimeoutException | ExecutionException unavailable) {
            task.cancel(true);
            return null;
        }
    }
    void cancel() { task.cancel(true); }

    // The TV route uses chunk 1ea03fe6. Only promote the exact same-origin
    // pair advertised by this document. Never reuse a previous build's hashes.
    private static final Pattern TV_STYLE = Pattern.compile(
        "<link href=/css/chunk-1ea03fe6\\.[0-9a-f]{8}\\.css rel=prefetch>");
    private static final Pattern TV_SCRIPT = Pattern.compile(
        "<link href=/js/chunk-1ea03fe6\\.[0-9a-f]{8}\\.js rel=prefetch>");

    static String trim(String html) {
        String filtered = html.replaceAll("<link href=/(?:js|css)/chunk-[a-zA-Z0-9.-]+ rel=prefetch>", "");
        int head = html.indexOf("<head>"), end = html.indexOf("</head>");
        int last = html.lastIndexOf("</script>",end);
        int first = filtered.indexOf("<script");
        if (head < 0 || first < head || last < head || html.toLowerCase(Locale.ROOT).contains("<base"))
            return filtered;
        // This page ends its head with a link-only block after the scripts.
        String links = html.substring(last + "</script>".length(),end);
        if (!links.replaceAll("<link [^<>]+>", "").trim().isEmpty()) return filtered;
        Matcher css = TV_STYLE.matcher(links), js = TV_SCRIPT.matcher(links);
        if (!css.find() || !js.find()) return filtered;
        String hints = css.group().replace("rel=prefetch","rel=preload as=style")
                     + js.group().replace("rel=prefetch","rel=preload as=script");
        if (css.find() || js.find()) return filtered;
        return filtered.substring(0,first) + hints + filtered.substring(first);
    }
    private static WebResourceResponse fetch(String url,String agent) throws IOException {
        HttpsURLConnection http = (HttpsURLConnection)new URL(url).openConnection();
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setConnectTimeout(1300);
        http.setReadTimeout(1300);
        http.setRequestProperty("User-Agent",agent);
        try {
            if (http.getResponseCode()!=200 || http.getContentType()==null ||
                !http.getContentType().startsWith("text/html") || http.getHeaderField("Set-Cookie")!=null) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = http.getInputStream()) {
                byte[] chunk = new byte[8192];
                for (int n; (n=input.read(chunk))!=-1;) {
                    if (Thread.currentThread().isInterrupted() || bytes.size()+n>65536) return null;
                    bytes.write(chunk,0,n);
                }
            }
            String original = bytes.toString("UTF-8");
            if (!original.contains("<meta charset=utf-8>") || !original.contains("</html>") ||
                    original.indexOf('\uFFFD') >= 0) return null;
            Map<String,String> headers = new HashMap<>();
            for (Map.Entry<String,List<String>> field : http.getHeaderFields().entrySet()) {
                String name = field.getKey();
                if (name==null || name.matches("(?i)Content-Length|Content-Encoding|Transfer-Encoding|Connection|ETag|Last-Modified|Cache-Control")) continue;
                if (field.getValue().size()!=1) return null;
                headers.put(name,field.getValue().get(0));
            }
            headers.put("Cache-Control","no-store");
            return new WebResourceResponse("text/html","UTF-8",200,"OK",headers,
                new ByteArrayInputStream(trim(original).getBytes(StandardCharsets.UTF_8)));
        } finally { http.disconnect(); }
    }
}
