package cn.jiankan.livetv;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import androidx.media3.common.C;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceInputStream;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.hls.HlsDataSourceFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Overlap one small manifest GET with decoder/player creation. A session
 * owns its own result. Also handles bounded retries of a late snapshot.
 * Video is always fetched by Media3. */
final class OpeningPlaylist implements HlsDataSourceFactory {
    private static final ExecutorService WORKERS = new ThreadPoolExecutor(
        0,2,15,TimeUnit.SECONDS,new SynchronousQueue<Runnable>());
    private final DataSource.Factory http;
    private final Uri uri;
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final long began = SystemClock.elapsedRealtime();
    private final FutureTask<byte[]> first;

    OpeningPlaylist(String address) {
        http = new DefaultHttpDataSource.Factory().setConnectTimeoutMs(2300).setReadTimeoutMs(3200);
        uri = Uri.parse(address);
        first = new FutureTask<>(this::fetch);
        try { WORKERS.execute(first); }
        catch (RejectedExecutionException busy) { cancel(); }
    }
    boolean matches(String address) {
        return uri.toString().equals(address) && SystemClock.elapsedRealtime()-began<1200;
    }
    void cancel() { first.cancel(true); }

    // A repeated, late media snapshot may be just ahead of publication.
    // Use the same small, bounded fetch. Only the station's original URL
    // qualifies. The HLS loader thread never waits for a slow retry.
    byte[] recheck(Uri requested, long waitMs) throws InterruptedException {
        if (!uri.equals(requested)) return null;
        Thread.sleep(waitMs);
        FutureTask<byte[]> retry = new FutureTask<>(this::fetch);
        try {
            WORKERS.execute(retry);
            return retry.get(700,TimeUnit.MILLISECONDS);
        } catch (ExecutionException | RejectedExecutionException | TimeoutException unavailable) {
            return null;
        } finally {
            retry.cancel(true);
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
        if (type!=C.DATA_TYPE_MANIFEST || first.isCancelled() || !claimed.compareAndSet(false,true))
            return normal;
        return new DataSource() {
            private DataSource active = normal;
            private boolean used;
            @Override public long open(DataSpec spec) throws IOException {
                active = normal;
                if (!used && uri.equals(spec.uri) && spec.httpMethod==DataSpec.HTTP_METHOD_GET &&
                        spec.position==0 && spec.length==C.LENGTH_UNSET && spec.httpRequestHeaders.isEmpty()) {
                    used = true;
                    long elapsed = SystemClock.elapsedRealtime()-began;
                    if (elapsed<1200) {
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
                        } catch (CancellationException | TimeoutException | ExecutionException ignored) {
                            // Let the normal HLS loader handle network errors and retries.
                        }
                    }
                }
                used = true;
                cancel();
                return active.open(spec);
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
