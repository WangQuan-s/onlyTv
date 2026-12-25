"""Network-free Android interfaces for running the real LivePlayer and TvActivity.

DirectPlayer and WebView expose explicit outcomes to the Java scenarios.
"""
STUBS = {
"android.annotation.SuppressLint": r"""
public @interface SuppressLint { String[] value(); }
""",
"android.graphics.Color": r"""
public class Color {public static final int BLACK=0xff000000;}
""",
"android.net.Uri": r"""
public class Uri {
  java.net.URI ref;
  public static Uri parse(String s){Uri u=new Uri();u.ref=java.net.URI.create(s);return u;}
  public String getHost(){return ref.getHost();}
  public String getPath(){return ref.getPath();}
  public String getScheme(){return ref.getScheme();}
  public String getQueryParameter(String key){
    if(ref.getQuery()!=null) for(String term:ref.getQuery().split("&")) if(term.startsWith(key+"="))return term.substring(key.length()+1);
    return null;
  }
  public String toString(){return ref.toString();}
}
""",
"org.json.JSONObject": r"""
public class JSONObject {public static String quote(String s){return (char)34+s+(char)34;}}
""",
"android.webkit.RenderProcessGoneDetail": r"""
public class RenderProcessGoneDetail {}
""",
"android.webkit.WebChromeClient": r"""
public class WebChromeClient {}
""",
"android.webkit.WebResourceError": r"""
public class WebResourceError { public int getErrorCode(){return -2;} }
""",
"android.webkit.WebResourceRequest": r"""
public interface WebResourceRequest {String getMethod(); android.net.Uri getUrl(); boolean isForMainFrame();}
""",
"android.webkit.WebResourceResponse": r"""
public class WebResourceResponse {
  public int status=200;
  public WebResourceResponse(Object... args){}
  public int getStatusCode(){return status;}
}
""",
"android.webkit.WebSettings": r"""
public class WebSettings {
  public static final int MIXED_CONTENT_NEVER_ALLOW=1;
  public String getUserAgentString(){return "Chrome/120.0.0.0";}
  public void setUserAgentString(String s){}
  public void setMixedContentMode(int m){}
 public void setJavaScriptEnabled(boolean value){} public void setBlockNetworkImage(boolean value){} public void setDomStorageEnabled(boolean value){} public void setMediaPlaybackRequiresUserGesture(boolean value){} public void setAllowFileAccess(boolean value){} public void setAllowContentAccess(boolean value){} public void setJavaScriptCanOpenWindowsAutomatically(boolean value){} public void setSupportMultipleWindows(boolean value){} public void setSupportZoom(boolean value){} public void setUseWideViewPort(boolean value){} public void setLoadWithOverviewMode(boolean value){}}
""",
"android.webkit.WebView": r"""
import java.util.*;
import java.util.function.Consumer;
public class WebView extends android.view.View {
  public static List<WebView> views=new ArrayList<>();
  public static String reply;
  public static boolean syncSuspend;

    public int calls, loads;
    public String lastProbe="";

  public boolean destroyed;
  public WebViewClient client; public String url;
  public long at;
  public Consumer<String> delayed;
  public WebView(android.content.Context c){super(c);views.add(this);}
  public void loadUrl(String link){url=link;loads++;at=android.os.SystemClock.elapsedRealtime()-1000000;}
  public void evaluateJavascript(String js,Consumer<String> callback){
    if(destroyed)throw new AssertionError("JS after WebView.destroy()");
    if(callback!=null) {
      calls++;lastProbe=js;
      if(js.contains("__jkSwitch.suspend()") && syncSuspend){callback.accept("false");return;}
      String value=js.contains("__jkSwitch.suspend()")?"true":"motion".equals(reply)?Long.toString(android.os.SystemClock.elapsedRealtime()):reply;
      if(value==null)delayed=callback;
      else new android.os.Handler(null).post(()->callback.accept(value));
    }
  }
  public void destroy(){if(destroyed || parent!=null)throw new AssertionError("destroy lifecycle");destroyed=true;}
  public void setWebChromeClient(WebChromeClient c){} public void setWebViewClient(WebViewClient c){client=c;}
  public void setOverScrollMode(int i){} public void setVerticalScrollBarEnabled(boolean b){}
  public void setHorizontalScrollBarEnabled(boolean b){} public void setBackgroundColor(int color){}
  public WebSettings getSettings(){return new WebSettings();}
  public String getUrl(){return url;}
  public void onResume(){} public void onPause(){} public void stopLoading(){}
}
""",
"android.webkit.WebViewClient": r"""
public class WebViewClient { public static final int ERROR_CONNECT=-6, ERROR_TIMEOUT=-8, ERROR_HOST_LOOKUP=-2, ERROR_IO=-7;
  public void onPageCommitVisible(WebView w,String s){}
  public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest r){return null;}
  public boolean shouldOverrideUrlLoading(WebView w,String s){return false;}
  public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return false;}
  public void onReceivedError(WebView w,int i,String s,String l){}
  public void onReceivedError(WebView w,WebResourceRequest r,WebResourceError e){}
  public void onReceivedHttpError(WebView w,WebResourceRequest r,WebResourceResponse p){}
  public boolean onRenderProcessGone(WebView w,RenderProcessGoneDetail d){return false;}
}
""",
"cn.jiankan.livetv.DirectPlayer": r"""
import android.content.Context;
import android.webkit.WebResourceResponse;
import android.widget.FrameLayout;
import android.os.SystemClock;
import java.util.*;
final class DirectPlayer { int status; boolean rateLimited(){return status==429;} int failureStatus(){return status;}
  interface Listener { void onPlaying(); void onFailed(boolean temporary,boolean connection); }
  final Listener listener;
  boolean playing;
  Integer target;
  static final List<Integer> attempts=new ArrayList<>();
  static final List<Long> times=new ArrayList<>();
  static DirectPlayer self;
  DirectPlayer(FrameLayout layer, Listener l){listener=l;self=this;}
  void start(Channels.Station s,OpeningPlaylist op,boolean restoring){
    stop();
    if(op!=null&&!op.matches(s.directUrl))throw new AssertionError("preloaded wrong source");
    status=0;target=s.no;attempts.add(target);times.add(SystemClock.elapsedRealtime());
  }
  void stop(){playing=false;target=null;}
  boolean hasPicture(){return playing;}
  boolean keepPicture(long elapsed){return false;}
  static void ready(){
    if(self.target==null)throw new AssertionError("direct ready without a session");
    self.playing=true;self.listener.onPlaying();
  }
  static void fail(boolean connection){
    if(self.target==null)throw new AssertionError("direct fail without a session");
    self.stop();self.listener.onFailed(false,connection);
  }
}
final class NetworkState {
  static boolean lost;
  static boolean offline(Context ignored){return lost;}
}
final class OpeningPlaylist {
  static int count;
  String url;boolean done;
  OpeningPlaylist(String s){url=s;count++;}
  boolean matches(String s){return !done&&url.equals(s);}
  void cancel(){done=true;}
}
final class TvPage {
  static TvPage begin(String s,String d){return null;}
  WebResourceResponse response(){return null;}
  void cancel(){}
}
""",
}
