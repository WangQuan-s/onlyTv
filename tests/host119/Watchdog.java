package cn.jiankan.livetv;

import android.os.Handler;
import android.graphics.SurfaceTexture;
import android.view.TextureView;
import android.widget.FrameLayout;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import java.io.IOException;
import java.util.Collections;

/** Drive the actual DirectPlayer timers and OpeningPlaylist with simulated
 * frames. Handler runs events at the same instant in insertion order. */
public final class Watchdog implements DirectPlayer.Listener {
    private int pictures, failures;
    private boolean retry, net;
    private final DirectPlayer player = new DirectPlayer(new FrameLayout(null),this);
    private final Channels.Station station = new Channels.Station();
    private final DataSpec spec = new DataSpec.Builder().setUri(station.directUrl).build();
    private final SurfaceTexture frames = new SurfaceTexture();
    private final OpeningPlaylist loading;

    @Override public void onPlaying() { pictures++; }
    @Override public void onFailed(boolean canRetry,boolean connection) {
        failures++;
        retry = canRetry;
        net = connection;
    }

    private void frame() { TextureView.listener.onSurfaceTextureUpdated(frames); }

    private Watchdog(boolean established) {
        Handler.reset();
        DefaultHttpDataSource.serve(200);
        loading = new OpeningPlaylist(station.directUrl);
        player.start(station,loading,false);
        Handler.advance(0);
        if (failures!=0 || ExoPlayer.listener==null) throw new AssertionError("Failed startup");
        if (established) {
            frame();
            frame();
            if (pictures!=1) throw new AssertionError("Missing first picture");
        }
    }

    private IOException error(int code) {
        if (code==-1) return new HttpDataSource.HttpDataSourceException(spec,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,HttpDataSource.HttpDataSourceException.TYPE_READ);
        return new HttpDataSource.InvalidResponseCodeException(code,"error",null,Collections.emptyMap(),spec,new byte[0]);
    }

    private void pending(int code) {
        if (code==0) return;
        LoadEventInfo event = new LoadEventInfo(17,spec,spec.uri,Collections.emptyMap(),0,20,0);
        loading.getRetryDelayMsFor(new LoadErrorHandlingPolicy.LoadErrorInfo(
            event,new MediaLoadData(C.DATA_TYPE_MEDIA),error(code),2));
    }

    private void check(boolean reconnect,boolean network,int status) {
        if (failures!=1 || retry!=reconnect || net!=network || player.failureStatus()!=status || Handler.pending()!=0)
            throw new AssertionError("Wanted "+reconnect+" "+network+" "+status+", got "+retry+" "+net+" "+
                player.failureStatus()+" failures="+failures+" pending="+Handler.pending());
    }

    private static void run() {
        int count = 0;
        for (boolean shown : new boolean[]{true,false}) {
            for (int code : new int[]{-1,0,408,500,502,503,504,403,404,410,429}) {
                Watchdog a = new Watchdog(shown);
                a.pending(code);
                Handler.advance(shown ? 6999 : 4399);
                if (a.failures!=0) throw new AssertionError("Early failure");
                Handler.advance(1);
                boolean network = code==-1 || code==408 || code>=500;
                a.check(shown && (code==0 || network),network,Math.max(0,code));
                count++;
            }
        }
        Watchdog completed = new Watchdog(true);
        completed.pending(503);
        completed.loading.onLoadTaskConcluded(17);
        Handler.advance(7000);
        completed.check(true,false,0);
        count++;

        // Timeout runs first and posts its decision. A queued frame or
        // terminal error still has one turn to supersede that decision.
        Watchdog resumed = new Watchdog(true);
        resumed.pending(-1);
        Handler.advance(4401);
        new Handler(null).postDelayed(resumed::frame,2599);
        Handler.advance(2600);
        if (resumed.failures!=0) throw new AssertionError("Late frame ignored");
        resumed.player.stop();
        count++;
        for (int code : new int[]{429,403,503}) {
            Watchdog ended = new Watchdog(true);
            ended.pending(code==503 ? 403 : 503);
            Handler.advance(4401);
            new Handler(null).postDelayed(() -> ExoPlayer.listener.onPlayerError(new PlaybackException(
                "response",ended.error(code),PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)),2599);
            Handler.advance(2600);
            ended.check(code==503,code==503,code);
            count++;
        }
        System.out.println("Passed "+count+" DirectPlayer timeout checks with simulated frames.");
    }

    public static void main(String[] args) {
        try {
            run();
            System.exit(0); // Speculative HTTP worker threads can remain idle.
        } catch (Throwable error) {
            error.printStackTrace();
            System.exit(1);
        }
    }
}
