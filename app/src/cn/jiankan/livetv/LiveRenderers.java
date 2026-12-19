package cn.jiankan.livetv;

import android.content.Context;
import android.os.Handler;
import android.util.Log;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import java.util.ArrayList;

/** Avoid decoding the entire prefix of a ten-second chunk on slow TV chips. */
final class LiveRenderers extends DefaultRenderersFactory {
    LiveRenderers(Context context) { super(context); }

    @Override protected void buildVideoRenderers(Context context, int extensions,
            MediaCodecSelector selector, boolean fallback, Handler handler,
            VideoRendererEventListener listener, long joiningMs, ArrayList<Renderer> output) {
        if (extensions != EXTENSION_RENDERER_MODE_OFF) {
            super.buildVideoRenderers(context,extensions,selector,fallback,handler,listener,joiningMs,output);
            return;
        }
        output.add(new MediaCodecVideoRenderer(context,getCodecAdapterFactory(),selector,
                joiningMs,fallback,handler,listener,50) {
            private boolean opening = true;
            @Override protected void onCodecInitialized(String name,MediaCodecAdapter.Configuration config,
                    long initializedMs,long durationMs) {
                super.onCodecInitialized(name,config,initializedMs,durationMs);
                if (!opening) return;
                opening = false;
                if (getState() != STATE_ENABLED || getStream() == null) return;
                // Exactly once, before feeding the first input buffer. HLS
                // keeps the sync frame at or before the start position. If
                // it isn't buffered yet the normal decoder path is unchanged.
                int skipped = skipSource(getLastResetPositionUs());
                if (skipped > 0 && Log.isLoggable("OnlyTvTiming",Log.DEBUG))
                    Log.d("OnlyTvTiming","preroll skipped " + skipped);
            }
        });
    }
}
