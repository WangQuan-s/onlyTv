"""No decoder or screen. Real loading policy, player session, Media3 errors and listener callbacks."""

core='cn.jiankan.livetv.'
ex='androidx.media3.exoplayer.'
STUBS = {
'android.graphics.SurfaceTexture':'''public class SurfaceTexture {long stamp; public long getTimestamp(){return ++stamp;}}''',
'android.graphics.Matrix':'public class Matrix {public void setScale(float a,float b,float c,float d){}}',
'android.widget.FrameLayout':'''public class FrameLayout {
 public FrameLayout(Object context){}
 public Object getContext(){return null;} public void setBackgroundColor(int color){}
 public void addView(Object v,int a,int b){} public void addView(Object v,LayoutParams p){}
 public Object getParent(){return null;}public void removeView(Object v){}
 public static class LayoutParams { public LayoutParams(int a,int b){} }
}''',
'android.view.Surface':'public class Surface {public Surface(Object image){} public void release(){}}',
'android.view.TextureView':'''import android.graphics.SurfaceTexture;
public class TextureView {
 public TextureView(Object context){} public static SurfaceTextureListener listener;
 public void setOpaque(boolean b){} public void setSurfaceTextureListener(SurfaceTextureListener l){listener=l;}
 public int getWidth(){return 1280;} public int getHeight(){return 720;}
 public void setTransform(Object o){}
 public interface SurfaceTextureListener {
  void onSurfaceTextureAvailable(SurfaceTexture t,int a,int b);
  void onSurfaceTextureSizeChanged(SurfaceTexture t,int a,int b);
  boolean onSurfaceTextureDestroyed(SurfaceTexture t);
  void onSurfaceTextureUpdated(SurfaceTexture t);
 }
}''',
core+'Channels':'''class Channels { static class Station {int no=2; String directUrl="https://example.invalid/live.m3u8";} }''',
core+'LiveRenderers':'''class LiveRenderers { LiveRenderers(Object c){} Object setEnableDecoderFallback(boolean b){return this;} }''',
core+'NetworkState':'class NetworkState { static boolean injectFailure(){return false;} }',
core+'FirstRefresh':'class FirstRefresh { FirstRefresh(Object p, Object s){} }',
core+'LiveWindowSource':'class LiveWindowSource { LiveWindowSource(Object p, Object s){} }',
ex+'DefaultLoadControl':'''public class DefaultLoadControl { public static class Builder {
 public Builder setBufferDurationsMs(int a,int b,int c,int d){return this;}
 public Builder setPrioritizeTimeOverSizeThresholds(boolean b){return this;}
 public Object build(){return this;}
}}''',
ex+'hls.HlsMediaSource':'''import androidx.media3.exoplayer.source.MediaSource;
public class HlsMediaSource { public static class Factory {
 public Factory(Object o){} public void setLoadErrorHandlingPolicy(Object p){}
 public void setPlaylistParserFactory(Object a){} public MediaSource createMediaSource(Object o){return null;}
}}''',
ex+'ExoPlayer':'''import androidx.media3.common.*;
public class ExoPlayer {
 public static Player.Listener listener;
 public static int released;
 public static class Builder {
 public Builder(Object o){} public Builder setLivePlaybackSpeedControl(Object o){return this;}
 public Builder setRenderersFactory(Object o){return this;}public Builder setLoadControl(Object o){return this;}
 public ExoPlayer build(){return new ExoPlayer();}
 }
 public void addListener(Player.Listener l){listener=l;} public void removeListener(Player.Listener l){}
 public void setVolume(float f){} public void setMediaSource(Object o){} public void prepare(){}
 public void play(){}public void setVideoSurface(Object s){} public boolean isPlaying(){return true;}
 public VideoSize getVideoSize(){return null;} public long getCurrentLiveOffset(){return 21000;}
 public long getTotalBufferedDuration(){return 0;} public int getPlaybackState(){return Player.STATE_BUFFERING;}
 public void release(){released++;}
}''',
}
