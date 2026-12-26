package cn.jiankan.livetv;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSourceInputStream;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.hls.HlsDataSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Overlap one small manifest GET with decoder/player creation. A session
 * owns its own result. Also handles bounded retries of a late snapshot.
 * Video is always fetched by Media3. */
final class OpeningPlaylist extends DefaultLoadErrorHandlingPolicy implements HlsDataSourceFactory {
    private static final ExecutorService WORKERS = new ThreadPoolExecutor(
        0,2,15,TimeUnit.SECONDS,new SynchronousQueue<Runnable>());
    private final DataSource.Factory http;
    private final Uri uri;
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final long began = SystemClock.elapsedRealtime();
    private final FutureTask<byte[]> first;
    private volatile DataSpec opening;
    private volatile boolean closed;
    private volatile FutureTask<byte[]> checking;
    private int lastStatus;
    // A frame timeout can win the race against Media3's final error.
    // Track only outstanding retries in this session, never error history.
    private final Map<Long,Integer> retrying = new HashMap<>();
    private static final int CONNECTION = -1;

    OpeningPlaylist(String address) {
        http = new DefaultHttpDataSource.Factory().setConnectTimeoutMs(2300).setReadTimeoutMs(3200);
        uri = Uri.parse(address);
        first = new FutureTask<>(this::fetch);
        try { WORKERS.execute(first); }
        catch (RejectedExecutionException busy) { first.cancel(false); }
    }
    boolean matches(String address) {
        return !closed && uri.toString().equals(address) && SystemClock.elapsedRealtime()-began<1200;
    }
    void cancel() {
        closed = true;
        first.cancel(true);
        FutureTask<byte[]> retry = checking;
        if (retry != null) retry.cancel(true);
    }

    private static boolean rejected(int code) {
        return code == 401 || code == 403 || code == 404 || code == 410 || code == 429;
    }

    static boolean networkCode(int code) {
        return code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT;
    }

    static boolean connectionError(int status) {
        return status == CONNECTION || status == 408 || status == 500 ||
            status == 502 || status == 503 || status == 504;
    }

    synchronized int pendingFailure() {
        if (closed) return 0;
        int result = 0;
        for (int status : retrying.values()) {
            // Never treat a refusal or rate limit as a reason to reconnect.
            if (status == 429) return status;
            if (result == 0 || !connectionError(status)) result = status;
        }
        return result;
    }

    @Override public synchronized void onLoadTaskConcluded(long id) {
        retrying.remove(id);
    }

    // Media3 reuses the same DataSpec for retries of one opening task. Avoid
    // spending the startup budget on a repeatedly rejected channel. Once the
    // manifest opens, all refreshes and all video chunks use the stock policy.
    @Override public synchronized long getRetryDelayMsFor(LoadErrorInfo error) {
        if (closed) return C.TIME_UNSET;
        long id = error.loadEventInfo.loadTaskId;
        retrying.remove(id);
        int type = error.mediaLoadData.dataType;
        int code = error.exception instanceof HttpDataSource.InvalidResponseCodeException
            ? ((HttpDataSource.InvalidResponseCodeException)error.exception).responseCode : 0;
        if (type == C.DATA_TYPE_MANIFEST &&
                error.loadEventInfo.dataSpec == opening && uri.equals(error.loadEventInfo.uri)) {
            int previous = lastStatus;
            lastStatus = code;
            if (code == 429 || (code == previous && error.errorCount > 1 && rejected(code)))
                return C.TIME_UNSET;
        } else lastStatus = 0;
        long delay = super.getRetryDelayMsFor(error);
        if (delay != C.TIME_UNSET && (type == C.DATA_TYPE_MEDIA || type == C.DATA_TYPE_MANIFEST)) {
            if (code != 0) retrying.put(id,code);
            else if (error.exception instanceof DataSourceException &&
                    networkCode(((DataSourceException)error.exception).reason)) retrying.put(id,CONNECTION);
        }
        return delay;
    }

    // A repeated, late media snapshot may be just ahead of publication.
    // Use the same small, bounded fetch. Only the station's original URL
    // qualifies. The HLS loader thread never waits for a slow retry.
    byte[] recheck(Uri requested, long waitMs) throws InterruptedException {
        if (closed || !uri.equals(requested)) return null;
        Thread.sleep(waitMs);
        FutureTask<byte[]> retry = new FutureTask<>(this::fetch);
        checking = retry;
        try {
            if (closed) return null;
            WORKERS.execute(retry);
            return retry.get(700,TimeUnit.MILLISECONDS);
        } catch (CancellationException | ExecutionException | RejectedExecutionException | TimeoutException unavailable) {
            return null;
        } finally {
            retry.cancel(true);
            checking = null;
        }
    }

    private byte[] fetch() throws IOException {
        DataSource source = http.createDataSource();
        DataSpec request = new DataSpec.Builder().setUri(uri).setFlags(DataSpec.FLAG_ALLOW_GZIP).build();
        try (DataSourceInputStream in = new DataSourceInputStream(source,request)) {
            in.open();
            // A redirect could change the base URI for relative chunk URLs.
            if (!uri.equals(source.getUri())) return null;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] block = new byte[4096];
            for (int n; (n=in.read(block))!=-1;) {
                if (Thread.currentThread().isInterrupted() || body.size()+n>65536) return null;
                body.write(block,0,n);
            }
            byte[] data = body.toByteArray();
            return data.length>7 && data[0]=='#' && data[1]=='E' && data[2]=='X' &&
                data[3]=='T' && data[4]=='M' && data[5]=='3' && data[6]=='U' ? data : null;
        }
    }

    @Override public DataSource createDataSource(int type) {
        DataSource normal = http.createDataSource();
        if (type!=C.DATA_TYPE_MANIFEST || !claimed.compareAndSet(false,true))
            return normal;
        return new DataSource() {
            private DataSource active = normal;
            private boolean used;
            @Override public long open(DataSpec spec) throws IOException {
                if (closed) throw new InterruptedIOException();
                active = normal;
                if (!used && uri.equals(spec.uri) && spec.httpMethod==DataSpec.HTTP_METHOD_GET &&
                        spec.position==0 && spec.uriPositionOffset==0 && spec.length==C.LENGTH_UNSET &&
                        spec.flags==DataSpec.FLAG_ALLOW_GZIP && spec.httpRequestHeaders.isEmpty() &&
                        spec.httpBody==null && spec.key==null && spec.customData==null) {
                    used = true;
                    opening = spec;
                    long elapsed = SystemClock.elapsedRealtime()-began;
                    if (!first.isCancelled() && elapsed<1200) {
                        try {
                            byte[] data = first.get(1200-elapsed,TimeUnit.MILLISECONDS);
                            if (data!=null) {
                                active = new ByteArrayDataSource(data);
                                if (Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                                    Log.d("OnlyTvTiming","playlist overlapMs "+elapsed+" totalMs "+
                                        (SystemClock.elapsedRealtime()-began));
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new InterruptedIOException();
                        } catch (ExecutionException failed) {
                            // This identical GET already received an explicit refusal.
                            // Pass it on so it counts as the first attempt.
                            Throwable cause = failed.getCause();
                            if (cause instanceof HttpDataSource.InvalidResponseCodeException &&
                                    rejected(((HttpDataSource.InvalidResponseCodeException)cause).responseCode))
                                throw (HttpDataSource.InvalidResponseCodeException)cause;
                        } catch (CancellationException | TimeoutException ignored) {
                            // Let the normal HLS loader handle network errors and retries.
                        }
                    }
                }
                used = true;
                // A full worker pool may skip the optional prefetch. A
                // cancelled tune must never fall through to a second GET.
                first.cancel(true);
                if (closed) throw new InterruptedIOException();
                long length = active.open(spec);
                opening = null;
                return length;
            }
            @Override public int read(byte[] b,int offset,int len) throws IOException {
                return active.read(b,offset,len);
            }
            @Override public Uri getUri() { return active.getUri(); }
            @Override public Map<String,List<String>> getResponseHeaders() { return active.getResponseHeaders(); }
            @Override public void addTransferListener(TransferListener listener) {
                normal.addTransferListener(listener);
            }
            @Override public void close() throws IOException { active.close(); }
        };
    }
}
