package cn.jiankan.livetv;
import android.os.Handler;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.webkit.WebView;
import static android.view.KeyEvent.*;
import java.lang.reflect.*;
import java.util.*;

public final class Routes {
  static int pass, fail;
  static TvActivity tv;
  static Guide guide;
  static Channels channels;
  static long now(){return SystemClock.elapsedRealtime();}
  static void waitMs(int ms){Handler.advance(ms);}
  static void require(boolean b,String msg){
    if (!b) throw new AssertionError(msg+"; t="+(now()-1000000)+" native="+DirectPlayer.attempts+
        " preload="+OpeningPlaylist.count+" pages="+WebView.views.size()+" mode="+guide.mode+" current="+current());
  }
  static int current(){return channels.at(channels.current).no;}
  static Object read(String k){
    try{Field f=TvActivity.class.getDeclaredField(k);f.setAccessible(true);return f.get(tv);}
    catch(ReflectiveOperationException e){throw new AssertionError(e);}
  }
  static void check(String label,Runnable task) {
    try {
      setup();
      task.run();
      tv.onPause();guide.onDetachedFromWindow();tv.onDestroy();waitMs(0);
      require(Handler.pending()==0,"teardown callbacks");
      for(WebView v:WebView.views)require(v.destroyed,"retained web instance");
      pass++; System.out.println("PASS "+label);
    } catch(Throwable e) {
      fail++;System.out.println("FAIL "+label);e.printStackTrace(System.out);
    }
  }
  static void tap(int key){
    long t=now(); for(int a:new int[]{ACTION_DOWN,ACTION_UP})
      require(tv.dispatchKeyEvent(new KeyEvent(t,t,a,key,0)),"unhandled "+key);
  }
  static void select(int n){tap(KEYCODE_0+n/10);tap(KEYCODE_0+n%10); require(current()==n,"channel not selected");}
  static void setup(){
    Handler.reset();NetworkState.lost=false;WebView.reply="motion";WebView.views.clear();WebView.syncSuspend=false;
    DirectPlayer.attempts.clear();DirectPlayer.times.clear();OpeningPlaylist.count=0;
    tv=new TvActivity();tv.getSharedPreferences("channels",0).edit().putInt("last",1).putString("recent","1,20").apply();
    tv.onCreate(null);guide=(Guide)read("guide");channels=(Channels)read("channels");tv.onResume();
    direct(2); require(WebView.views.isEmpty(),"cold web without failed native");
  }
  static void direct(int n){
    require(current()==n&&Objects.equals(DirectPlayer.self.target,n),"expected direct "+n);
  }
  static void web(int n){
    require(current()==n&&guide.mode==Guide.PLAYING&&DirectPlayer.self.target==null,"expected confirmed web "+n);
    require(!last().destroyed,"active view destroyed");
  }
  static WebView last(){return WebView.views.get(WebView.views.size()-1);}
  static void fallback(boolean connection){
    int n=current();direct(n);waitMs(500);DirectPlayer.fail(connection);waitMs(250);web(n);
  }
  static void outage(boolean connection) {
      direct(2);DirectPlayer.ready();waitMs(130000);
      DirectPlayer.self.stop();DirectPlayer.self.listener.onFailed(true,connection);
      waitMs(800);WebView.reply="-1";DirectPlayer.fail(connection);waitMs(19200);
      require(guide.mode==Guide.ERROR&&guide.retrying==connection,"20 s retry eligibility");
  }
  static void reconnectThenTimeout(int status) {
      DirectPlayer.ready();
      waitMs(3000);
      DirectPlayer.self.stop();
      DirectPlayer.self.listener.onFailed(true,true);
      direct(2);
      waitMs(4400);
      WebView.reply="-1";
      DirectPlayer.self.status=status;
      DirectPlayer.fail(false);
  }
  static void pageStatus(int status) {
      WebView w=last();
      android.webkit.WebResourceResponse response=new android.webkit.WebResourceResponse();
      response.status=status;
      w.client.onReceivedHttpError(w,new android.webkit.WebResourceRequest(){
          public String getMethod(){return "GET";}
          public boolean isForMainFrame(){return true;}
          public android.net.Uri getUrl(){return android.net.Uri.parse(w.url);}
      },response);
      waitMs(0);
  }
  static void mediaFailure(String code,boolean retry) {
      select(49);waitMs(150);web(49);
      WebView.reply="-11";waitMs(140);
      require(WebView.views.size()==1,"unconfirmed error restarted player");
      WebView.reply=code;waitMs(1000);
      require(WebView.views.size()==2,"missing web recovery");
      WebView.reply="-1";waitMs(20000);
      require(guide.mode==Guide.ERROR && guide.retrying==retry,"web network evidence");
      waitMs(5000);
      require(WebView.views.size()==(retry?3:2),"unexpected web retry");
  }
  public static void main(String[] args) {
    check("Direct transport error survives silent reconnect and empty page",()->{
        reconnectThenTimeout(0);waitMs(15600);
        require(guide.mode==Guide.ERROR && guide.retrying,"lost original network failure");
        waitMs(4999);require(DirectPlayer.attempts.size()==2,"too early");
        waitMs(1);direct(2);DirectPlayer.ready();waitMs(180000);
        require(guide.mode==Guide.PLAYING&&DirectPlayer.attempts.size()==3,"unwanted retry");
    });
    for(int status:new int[]{401,403,404,410,429}){
        check("Explicit native HTTP "+status+" ends network evidence",()->{
            reconnectThenTimeout(status); waitMs(100000);
            require(guide.mode==Guide.ERROR&&!guide.retrying&&DirectPlayer.attempts.size()==2,"repeated refusal");
        });
        check("Explicit page HTTP "+status+" ends network evidence",()->{
            reconnectThenTimeout(0);pageStatus(status);waitMs(100000);
            require(guide.mode==Guide.ERROR&&!guide.retrying&&DirectPlayer.attempts.size()==2,"web refusal");
        });
    }
    check("Confirmed web network error allows delayed recovery",()->mediaFailure("-13",true));
    check("Ended programme has no transport error",()->mediaFailure("-12",false));
    check("Delayed offline recovery cannot escape a new selection",()->{
        reconnectThenTimeout(0);waitMs(20500);select(21);DirectPlayer.ready();waitMs(300000);
        require(current()==21&&DirectPlayer.attempts.equals(Arrays.asList(2,2,21)),"wrong selection");
    });
    check("Wi-Fi connected WAN failed then restored, no key necessary",()->{
        outage(true);
        WebView.reply="motion";waitMs(4999);require(DirectPlayer.attempts.size()==2,"early reconnect");
        waitMs(1);direct(2);DirectPlayer.ready();waitMs(240000);
        require(DirectPlayer.attempts.size()==3&&guide.mode==Guide.PLAYING,"wrong retry count");
    });
    check("second and third recovery use 15 / 30 s delays and fresh 20s deadlines",()->{
        outage(true);
        for(int gap:new int[]{5000,15000,30000}){
            int before=DirectPlayer.attempts.size();waitMs(gap-1);
            require(guide.mode==Guide.ERROR&&guide.retrying&&DirectPlayer.attempts.size()==before,"too soon");
            waitMs(1);direct(2);DirectPlayer.fail(true);waitMs(19999);
            require(guide.mode==Guide.LOADING,"short attempt"); waitMs(1);
        }
        int count=WebView.views.size();
        waitMs(600000);require(DirectPlayer.attempts.size()==5&&!guide.retrying&&guide.mode==Guide.ERROR&&count==WebView.views.size(),"endless retry");
        tap(KEYCODE_DPAD_RIGHT);direct(2);DirectPlayer.ready();require(guide.mode==Guide.PLAYING,"manual retry");
    });
    check("manual selection cancels WAN retry",()->{
        outage(true);waitMs(4999);select(21);DirectPlayer.ready();waitMs(200000);
        direct(21);require(DirectPlayer.attempts.size()==3,"old timer took over");
    });
    check("manual retry cancels WAN timer",()->{
        outage(true);waitMs(4999);tap(KEYCODE_DPAD_LEFT);DirectPlayer.ready();waitMs(200000);
        direct(2);require(DirectPlayer.attempts.size()==3,"duplicate attempt");
    });
    check("background suspends scheduled network work",()->{
        outage(true);tv.onPause();waitMs(60000);require(DirectPlayer.attempts.size()==2,"retry in background");
        tv.onResume();direct(2);DirectPlayer.ready();waitMs(25000);require(DirectPlayer.attempts.size()==3,"stale retry");
    });
    check("offline wins over pending retry then restores exactly once",()->{
        outage(true);NetworkState.lost=true;waitMs(30000);
        require(guide.mode==Guide.OFFLINE&&DirectPlayer.attempts.size()==2,"reconnected offline");
        NetworkState.lost=false;waitMs(800);direct(2);DirectPlayer.ready();waitMs(60000);
        require(DirectPlayer.attempts.size()==3,"stale reconnect on link up");
    });
    check("recovery leaves open menu focus intact",()->{
        outage(true);tap(KEYCODE_DPAD_CENTER);tap(KEYCODE_DPAD_DOWN);
        int focus=((ChannelMenu)read("menu")).focus(); waitMs(5000);direct(2);DirectPlayer.ready();
        require(guide.menu&&focus==((ChannelMenu)read("menu")).focus()&&focus!=channels.current,"cursor replaced");
    });
    check("decoder-only failures never qualify for late retries",()->{
        outage(false);waitMs(600000);require(DirectPlayer.attempts.size()==2&&!guide.retrying,"decoder retry storm");
    });
    check("cold tune timeout has no network extension",()->{
        WebView.reply="-1";DirectPlayer.fail(true);waitMs(20000);
        require(guide.mode==Guide.ERROR&&!guide.retrying,"extended initial wait");waitMs(500000);
        require(DirectPlayer.attempts.size()==1,"cold network retry");
    });
    check("successful recovery clears evidence before unrelated failure",()->{
        outage(true);waitMs(5000);DirectPlayer.ready();waitMs(15000);
        DirectPlayer.fail(false);waitMs(20000);require(guide.mode==Guide.ERROR&&!guide.retrying,"inherited evidence");
    });
    check("direct 429 blocks automatic outer retry even after fast page failure",()->{
        DirectPlayer.self.status=429;WebView.reply="-2";DirectPlayer.fail(false);
        waitMs(60000);require(guide.mode==Guide.ERROR&&!guide.retrying&&DirectPlayer.attempts.size()==1,"429 retried");
        DirectPlayer.self.status=0;select(21);direct(21);DirectPlayer.ready();
    });
    check("short-lived successes cannot restore network retry budget",()->{
        outage(true);
        for(int gap:new int[]{5000,15000,30000}){
            waitMs(gap);direct(2);DirectPlayer.ready();waitMs(3000);DirectPlayer.fail(true);waitMs(20000);
        }
        require(guide.mode==Guide.ERROR&&!guide.retrying,"retry budget reset");waitMs(300000);
        require(DirectPlayer.attempts.size()==5,"never-ending attempts");
    });
    System.out.println("TOTAL "+pass+" passed, "+fail+" failed");
    if(fail!=0) throw new AssertionError("failed");
  }
}
