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
  static void downEvent(long downAt,int action,int repeat,boolean cancelled){
    tv.dispatchKeyEvent(new KeyEvent(downAt,now(),action,KEYCODE_DPAD_DOWN,repeat) {
      @Override public boolean isCanceled(){return cancelled;}
    });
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
  static void stalledPrimary(int channel,int nativeWait,String reply) {
      if (current()!=channel) select(channel);
      direct(channel);
      WebView.reply=reply;
      waitMs(nativeWait);DirectPlayer.fail(true);
      WebView first=last();
      waitMs(14400-nativeWait);
      require(!first.destroyed,"premature switch while primary still has time");
      waitMs(350);
      require(first.destroyed && WebView.views.size()==2 && !first.url.equals(last().url),
          "backup did not receive the last five seconds");
      waitMs(4500);
      require(guide.mode==Guide.LOADING,"backup lost original tune window");
      WebView.reply="motion";waitMs(250);web(channel);
      waitMs(6000);web(channel);
      require(WebView.views.size()==2,"successful backup superseded");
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
  static void mixedSession(){
      DirectPlayer.ready();
      int expected=channels.current, switches=0;
      long started=now();
      // One activity for 72 h of virtual time. Alternate native and web
      // stations, with full wraparounds and periodic trips to the launcher.
      for(int i=0;i<1200;i++){
          if(i%3==0) expected=channels.indexOfNumber(49+(i/3)%6);
          else if(i%3==1) expected=Channels.wrap(expected+1,channels.count());
          else expected=channels.indexOfNumber(i%2==0?21:2);
          int number=channels.at(expected).no;
          int previous=current();
          if(i%3==1) {tap(KEYCODE_DPAD_DOWN);waitMs(55);}
          else select(number);
          require(number!=previous && current()==number,"incorrect tune at "+i);
          if(channels.at(expected).directUrl!=null){
              direct(number);
              DirectPlayer.ready();
          }else{
              waitMs(6000);web(number);
          }
          switches++;
          if(i%29==0){
              tv.onPause();waitMs(i%2==0?3000:13000);tv.onResume();
              if(channels.at(expected).directUrl!=null){
                  direct(number);DirectPlayer.ready();
              }else{waitMs(200);web(number);}
          }
          waitMs((int)(started+(i+1)*216000L-now()));
          require(guide.mode==Guide.PLAYING && current()==number,"late selection at "+i);
          require(tv.getSharedPreferences("channels",0).getInt("last",-1)==number-1,"wrong saved station");
          int live=0;
          for(WebView v:WebView.views) if(!v.destroyed) live++;
          boolean nativePicture=channels.at(expected).directUrl!=null;
          require(live==(nativePicture?0:1) && DirectPlayer.self.playing==nativePicture,"player overlap");
          require(Handler.pending()==(nativePicture?1:2),"accumulating application timers");
      }
      System.out.println("  "+switches+" mixed tunes in "+(now()-started)/3600000+" simulated hours");
  }
  public static void main(String[] args) {
    check("CCTV-1 matched page with no video still gets a backup",()->stalledPrimary(1,4400,"-7"));
    check("CCTV-1 attached without a frame still gets a backup",()->stalledPrimary(1,6000,"-5"));
    check("CCTV-2 attached without a frame still gets a backup",()->stalledPrimary(2,4400,"-5"));
    check("Backup budget starts with the tune, even after a fast direct failure",()->stalledPrimary(2,200,"-5"));
    check("Do not replace a decoder that has just shown its first frame",()->{
        WebView.reply="-5";waitMs(4400);DirectPlayer.fail(true);
        waitMs(9550);WebView.reply="-10";waitMs(1200);
        require(WebView.views.size()==1,"abandoned a fresh frame");
        WebView.reply="motion";waitMs(200);web(2);waitMs(7000);web(2);
    });
    check("A single frozen first frame cannot consume the backup window",()->{
        WebView.reply="-5";waitMs(4400);DirectPlayer.fail(true);
        waitMs(9550);WebView.reply="-10";waitMs(1500);
        require(WebView.views.size()==1,"missing first frame grace");
        waitMs(800);require(WebView.views.size()==2,"no fallback after stalled decoder");
        WebView.reply="motion";waitMs(250);web(2);
    });
    check("Single-route startup retains the full deadline",()->{
        WebView.reply="-5";select(49);waitMs(18900);
        require(WebView.views.size()==1 && !last().destroyed,"premature single page timeout");
        WebView.reply="motion";waitMs(300);web(49);
    });
    check("A newly selected channel owns a fresh backup window",()->{
        WebView.reply="-5";waitMs(4400);DirectPlayer.fail(true);waitMs(9950);
        select(3);direct(3);DirectPlayer.ready();waitMs(30000);direct(3);
        require(guide.mode==Guide.PLAYING && WebView.views.size()==1,"old fallback fired on new station");
    });
    check("Backup attempt shares the twenty second deadline",()->{
        WebView.reply="-5";waitMs(4400);DirectPlayer.fail(true);
        waitMs(15599);require(guide.mode==Guide.LOADING && WebView.views.size()==2,"invalid fallback budget");
        waitMs(1);require(guide.mode==Guide.ERROR && last().destroyed,"extra wait after second page");
    });
    check("Virtual soak with real activity and route selection",Routes::mixedSession);
    check("Renderer death on reused page belongs to the current selection",()->{
        select(49);waitMs(150);web(49);WebView old=last();
        android.webkit.WebViewClient former=old.client;
        select(50);waitMs(150);web(50);
        require(last()==old,"shared page not reused");
        former.onRenderProcessGone(old,null);waitMs(200);web(50);
        require(last()!=old&&old.destroyed,"dead renderer still in use");
        former.onRenderProcessGone(old,null);waitMs(30000);web(50);
        require(WebView.views.size()==2,"duplicate recovery");
    });
    check("Renderer death during a pause cannot start a background load",()->{
        select(49);waitMs(150);web(49);WebView w=last();
        tv.onPause();w.client.onRenderProcessGone(w,null);waitMs(30000);
        require(w.destroyed&&WebView.views.size()==1,"reopened in background");
        tv.onResume();waitMs(200);web(49);
    });
    check("Offline key-up expiry commits once on reconnection",()->{
        long t=now();downEvent(t,ACTION_DOWN,0,false);
        waitMs(550);direct(3);downEvent(t,ACTION_DOWN,1,false);
        NetworkState.lost=true;waitMs(1000);NetworkState.lost=false;
        waitMs(1400);direct(4);DirectPlayer.ready();
        downEvent(t,ACTION_DOWN,2,false);downEvent(t,ACTION_UP,0,false);
        waitMs(60000);direct(4);
        require(DirectPlayer.attempts.equals(Arrays.asList(2,3,4)),"stale repeat");
    });
    check("Released channel step survives old native error during debounce",()->{
        DirectPlayer.ready();tap(KEYCODE_DPAD_DOWN);waitMs(40);
        DirectPlayer.fail(true);waitMs(14);require(current()==2,"selected prematurely");
        waitMs(1);direct(3);DirectPlayer.ready();waitMs(90000);direct(3);
        require(guide.mode==Guide.PLAYING&&WebView.views.size()==1,"stale callback");
    });
    check("Repeats continue from preview if native reconnects mid-gesture",()->{
        DirectPlayer.ready();long t=now();downEvent(t,ACTION_DOWN,0,false);
        waitMs(550);downEvent(t,ACTION_DOWN,1,false);
        DirectPlayer.self.stop();DirectPlayer.self.listener.onFailed(true,true);
        waitMs(330);downEvent(t,ACTION_DOWN,2,false);downEvent(t,ACTION_UP,0,false);
        direct(5);DirectPlayer.ready();waitMs(90000);
        require(DirectPlayer.attempts.equals(Arrays.asList(2,2,5)),"intermediate channels started");
    });
    check("Cancelled preview does not displace the recovering channel",()->{
        DirectPlayer.ready();long t=now();downEvent(t,ACTION_DOWN,0,false);
        DirectPlayer.self.stop();DirectPlayer.self.listener.onFailed(true,true);
        waitMs(550);downEvent(t,ACTION_DOWN,1,false);downEvent(t,ACTION_UP,0,true);
        direct(2);DirectPlayer.ready();waitMs(30000);direct(2);
        require(DirectPlayer.attempts.size()==2,"cancellation restarted decoder");
    });
    check("A released web step survives a renderer exit",()->{
        select(49);waitMs(150);web(49);tap(KEYCODE_DPAD_DOWN);
        WebView old=last();old.client.onRenderProcessGone(old,null);
        waitMs(400);web(50);waitMs(90000);web(50);
    });
    check("Confirmed step remains selected across offline detection",()->{
        select(49);waitMs(150);web(49);NetworkState.lost=true;
        waitMs(2320);tap(KEYCODE_DPAD_DOWN);waitMs(60);
        require(guide.mode==Guide.OFFLINE && current()==50,"link loss ate a completed tap");
        NetworkState.lost=false;waitMs(1500);web(50);
    });
    check("Offline detection does not commit cancelled loading repeats",()->{
        long t=now();downEvent(t,ACTION_DOWN,0,false);
        waitMs(550);direct(3);downEvent(t,ACTION_DOWN,1,false);
        NetworkState.lost=true;waitMs(500);
        require(guide.mode==Guide.OFFLINE,"offline signal");
        downEvent(t,ACTION_UP,0,true);NetworkState.lost=false;waitMs(2000);
        direct(3);DirectPlayer.ready();waitMs(90000);direct(3);
    });
    check("Pause during network recovery clears pending release",()->{
        DirectPlayer.ready();tap(KEYCODE_DPAD_DOWN);DirectPlayer.fail(true);
        tv.onPause();waitMs(90000);tv.onResume();direct(2);
        DirectPlayer.ready();waitMs(60000);direct(2);
    });
    check("Repeated short pictures cannot recycle the early retry forever",()->{
        WebView.reply="-2";
        for(int i=0;i<2;i++){
            direct(2);DirectPlayer.ready();waitMs(3000);DirectPlayer.fail(false);
            waitMs(2*(150+3*140)+4500);
        }
        waitMs(180000);
        require(guide.mode==Guide.ERROR&&!guide.retrying&&DirectPlayer.attempts.size()==2,"unbounded cold restart");
        tap(KEYCODE_DPAD_RIGHT);direct(2);
    });
    check("Stable playback renews the early retry",()->{
        WebView.reply="-2";
        for(int i=0;i<2;i++){
            DirectPlayer.ready();waitMs(i==0?3000:120000);DirectPlayer.fail(false);
            waitMs(2*(150+3*140)+4500);direct(2);
        }
        require(DirectPlayer.attempts.size()==3,"stable recovery was blocked");
    });
    check("Repeated frame-counter stalls use the bounded web recovery path",()->{
        select(49);waitMs(150);web(49);
        for(int i=0;i<3;i++){
            WebView.reply="-14"; waitMs(10139);
            require(WebView.views.size()==i+1,"premature reset");
            waitMs(1);
            if(i==1) {
                require(guide.mode==Guide.ERROR&&guide.retrying,"second interruption must back off");
                waitMs(4500);
            }
            if(i<2){
                require(WebView.views.size()==i+2,"missed confirmed freeze");
                WebView.reply="motion";waitMs(150);web(49);
            }
        }
        waitMs(90000);
        require(guide.mode==Guide.ERROR&&!guide.retrying&&WebView.views.size()==3,"unbounded reload");
    });
    check("HD fallback does not shorten counter confirmation to eight seconds",()->{
        select(1);fallback(false);web(1);
        WebView hd=last();WebView.reply="-14";waitMs(10039);
        require(!hd.destroyed,"HD route abandoned before confirmation");
        waitMs(1);require(hd.destroyed,"HD counter stall ignored");
        WebView.reply="motion";waitMs(150);web(1);
    });
    check("Transient frame loss and late callbacks do not restart a new selection",()->{
        select(49);waitMs(150);web(49);WebView.reply="-14";waitMs(10139);
        WebView.reply="motion";waitMs(2501);web(49);
        WebView.reply=null;waitMs(2500);WebView old=last();
        require(old.delayed!=null,"missing late callback");select(21);DirectPlayer.ready();
        old.delayed.accept("-14");waitMs(90000);direct(21);
        require(WebView.views.size()==1,"unnecessary reload");
    });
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
