package cn.jiankan.livetv;

import android.graphics.Canvas;
import android.os.Handler;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import static android.view.KeyEvent.*;
import java.lang.reflect.Field;
import java.util.Arrays;

/** Run through the actual activity, channel models, guide and timed callbacks.
 * The Android host, remote clock and playback results are simulated by run.py. */
public final class Host119 {
    private static TvActivity tv;
    private static LivePlayer player;
    private static Guide guide;
    private static ChannelPad pad;
    private static boolean baseline;
    private static int passed,failed;

    private static <T> T read(String name, Class<T> type) {
        try {
            Field f = TvActivity.class.getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(tv));
        } catch(ReflectiveOperationException e){ throw new AssertionError(e); }
    }

    private static String words(){
        Canvas c = new Canvas();
        guide.onDraw(c);
        return String.join(" | ",c.texts);
    }
    private static void require(boolean success,String reason){
        if(!success)throw new AssertionError(reason+" at "+(SystemClock.uptimeMillis()-1000000)
            +" ms, starts="+player.starts+", text="+words());
    }
    private static void starts(Integer... expected){
        require(player.starts.equals(Arrays.asList(expected)), "Wanted starts "+Arrays.toString(expected));
    }
    private static void waitMs(long ms){ Handler.advance(ms); }
    private static void press(int key,int hold){
        long t = SystemClock.uptimeMillis();
        require(tv.dispatchKeyEvent(new KeyEvent(t,t,ACTION_DOWN,key,0)),"Unhandled down event");
        waitMs(hold);
        require(tv.dispatchKeyEvent(new KeyEvent(t,t+hold,ACTION_UP,key,0)),"Unhandled up event");
    }
    private static void tap(int key){ press(key,0); }
    private static long beginOk(){
        long t=SystemClock.uptimeMillis();
        tv.dispatchKeyEvent(new KeyEvent(t,t,ACTION_DOWN,KEYCODE_DPAD_CENTER,0));
        return t;
    }
    private static void releaseOk(long t){
        tv.dispatchKeyEvent(new KeyEvent(t,SystemClock.uptimeMillis(),ACTION_UP,KEYCODE_DPAD_CENTER,0));
    }
    private static long beginDown(){
        long t=SystemClock.uptimeMillis();
        tv.dispatchKeyEvent(new KeyEvent(t,t,ACTION_DOWN,KEYCODE_DPAD_DOWN,0));
        return t;
    }
    private static void repeatDown(long t,int count){
        tv.dispatchKeyEvent(new KeyEvent(t,SystemClock.uptimeMillis(),ACTION_DOWN,KEYCODE_DPAD_DOWN,count));
    }
    private static long holdDuringLoad(){
        number(2);
        long t=beginDown();
        waitMs(550);starts(1,2,3);
        repeatDown(t,1);
        waitMs(350);
        repeatDown(t,2);
        starts(1,2,3);
        return t;
    }
    private static void release(long t, boolean canceled){
        tv.dispatchKeyEvent(new KeyEvent(t,SystemClock.uptimeMillis(),ACTION_UP,KEYCODE_DPAD_DOWN,0){
            @Override public boolean isCanceled(){return canceled;}
        });
    }
    private static void digit(int n){ tap(KEYCODE_0+n); }
    private static void number(int n){ digit(n/10); digit(n%10); }
    private static void back(){ tap(KEYCODE_BACK); }
    private static void phoneTap(final float x, final float y){
        View.width=2400;
        View.height=1080;
        for (final int action : new int[] {MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            require(guide.onTouchEvent(new MotionEvent(){
                @Override public int getAction(){return action;}
                @Override public float getX(){return x;}
                @Override public float getY(){return y;}
            }),"Touch ignored");
        }
    }
    private static void openPad(){
        press(KEYCODE_DPAD_CENTER,850);
        require(pad.active()&&!guide.menu,"Missing numeric keypad");
    }
    private static void launch(){
        Handler.reset();
        View.width=1280;
        View.height=720;
        NetworkState.lost=false;
        tv = new TvActivity();
        tv.onCreate(null);
        player=read("player",LivePlayer.class);
        guide=read("guide",Guide.class);
        pad=read("pad",ChannelPad.class);
        tv.onResume();
        player.ready();
        waitMs(9000);
        starts(1);
    }
    private static void change(){
        number(21);
        starts(1,21);
        player.ready();
        require(words().contains("返回键看")&&words().contains("01"),"No undo cue");
    }
    private static void verifyUndo(boolean expected){
        boolean cue=words().contains("返回键看")&&words().contains("01");
        require(cue==expected,"Unexpected undo cue visibility");
        back();
        require(!tv.isFinishing(),"Back exited immediately");
        if(expected) {
            starts(1,21,1);
            player.ready();
            waitMs(10000);
            starts(1,21,1);
            require(guide.mode==Guide.PLAYING,"Late callback interrupted prior channel");
        } else {
            starts(1,21);
            require(words().contains("再按一次返回键退出"),"Expected exit hint");
        }
    }
    private static void burst(int... gaps) {
        for(int gap:gaps){
            press(KEYCODE_DPAD_DOWN,30);
            waitMs(gap-30);
        }
        press(KEYCODE_DPAD_DOWN,30);
        waitMs(1500);
    }
    // Keep a single activity alive across the whole run. The selected channel
    // must match the actual playback request, including wrap and reversals.
    private static void cycleRemote(){
        Channels list=read("channels",Channels.class);
        java.util.Random random=new java.util.Random(20261225);
        int expected=0;
        int inputs=0;
        for(int pass=0;pass<2*list.count()+1000;pass++){
            boolean single=pass<2*list.count();
            for(int n=0;n<(single?1:50);n++){
                boolean down=single?pass<list.count():random.nextInt(4)!=0;
                int hold=10+random.nextInt(60);
                press(down?KEYCODE_DPAD_DOWN:KEYCODE_DPAD_UP,hold);
                expected=(expected+(down?1:-1)+list.count())%list.count();
                inputs++;
                waitMs(15+random.nextInt(245));
            }
            waitMs(400);
            require(list.current==expected,"Incorrect final selection in burst "+pass);
            int count=player.starts.size();
            require(player.starts.get(count-1)==list.at(expected).no,"Stale request in burst "+pass);
            if(guide.mode==Guide.LOADING)player.ready();
            waitMs(8100);
            require(guide.mode==Guide.PLAYING && player.starts.size()==count,"Late tune in burst "+pass);
            require(Handler.pending()==1,"Callback buildup in burst "+pass);
        }
        System.out.println("  Remote inputs "+inputs+" on "+list.count()+" channels, "+(player.starts.size()-1)+" starts");
    }
    private static void check(String name,Runnable test) {
        try {
            launch();
            test.run();
            tv.onPause();
            guide.onDetachedFromWindow();
            tv.onDestroy();
            passed++;
            System.out.println((baseline?"REFERENCE ":"PASS ")+name);
        }catch(AssertionError error){
            failed++;
            System.out.println("FAIL "+name+" "+error.getMessage());
        }
    }
    public static void main(String[] args){
        baseline=args.length==1 && "--baseline".equals(args[0]);
        if(baseline)System.out.println("Reference mode verifies the 1.18 outcomes, including known problems."
            +" Case names describe the intended behavior of the current release.");
        if(!baseline)check("Continuous remote session across all stations",Host119::cycleRemote);
        check("01 to 21 undo active at 7999ms",()->{
            change();waitMs(7999);verifyUndo(true);
        });
        check("01 to 21 expiry at 8000ms",()->{
            change();waitMs(8000);verifyUndo(false);
        });
        check("Back dismisses menu first, then original channel",()->{
            change();waitMs(3500);tap(KEYCODE_DPAD_CENTER);
            require(guide.menu,"Expected channel menu");
            waitMs(2200);back();starts(1,21);
            require(!guide.menu,"Menu left open");
            waitMs(100);verifyUndo(!baseline);
        });
        check("Menu closure never extends original 8s",()->{
            change();waitMs(2500);tap(KEYCODE_DPAD_CENTER);
            waitMs(5200);back();waitMs(300);verifyUndo(false);
        });
        check("Expiry during browsing keeps menu active",()->{
            change();waitMs(2800);tap(KEYCODE_DPAD_CENTER);waitMs(5800);
            require(guide.menu,"Menu closed at badge timeout");back();verifyUndo(false);
        });
        check("First frame while browsing starts original undo deadline",()->{
            number(21);tap(KEYCODE_DPAD_CENTER);waitMs(4300);player.ready();
            waitMs(7999);require(guide.menu,"Playback stole focus");back();verifyUndo(!baseline);
        });
        check("Eight seconds run from first frame, not menu dismissal",()->{
            number(21);tap(KEYCODE_DPAD_CENTER);waitMs(3100);player.ready();
            waitMs(4500);back();waitMs(3500);verifyUndo(false);
        });
        check("Confirm current row keeps remaining undo",()->{
            change();waitMs(1700);tap(KEYCODE_DPAD_CENTER);waitMs(2000);tap(KEYCODE_DPAD_CENTER);
            starts(1,21);require(!guide.menu,"Menu left open");verifyUndo(!baseline);
        });
        check("Re-entering 21 does not restart the undo clock",()->{
            change();waitMs(7600);number(21);waitMs(400);starts(1,21);verifyUndo(false);
        });
        check("Cancel keypad, keep original remaining time",()->{
            change();waitMs(3400);openPad();digit(2);digit(1);waitMs(800);
            back();require(!pad.active(),"Keypad remains active");starts(1,21);
            waitMs(500);verifyUndo(!baseline);
        });
        check("Expiry while keypad active never selects a channel",()->{
            change();waitMs(3400);openPad();digit(2);waitMs(8000);
            require(pad.active(),"Keypad closed due to badge expiry");back();verifyUndo(false);
        });
        check("Invalid 16 ends before undo deadline",()->{
            change();waitMs(3500);number(16);
            require(words().contains("没有 16 台"),"Invalid number hint missing");
            require(!words().contains("返回键看"),"Overlapping undo and error cues");
            starts(1,21);waitMs(2300);verifyUndo(!baseline);
        });
        check("Invalid number near 8s does not extend undo",()->{
            change();waitMs(7600);number(16);waitMs(2300);verifyUndo(false);
        });
        check("First Back dismisses invalid 16, next Back restores 01",()->{
            change();waitMs(3700);number(16);waitMs(150);
            require(words().contains("没有 16 台"),"Invalid number was not visible");
            back();starts(1,21);
            require(!words().contains("没有 16 台"),"Invalid hint still visible");
            require(words().contains("再按一次返回键退出")==baseline,"Exit armed by dismissal");
            if(!baseline){waitMs(4149);verifyUndo(true);}
        });
        check("Back dismisses late 16 without arming exit or restoring 01",()->{
            change();waitMs(7700);number(16);waitMs(600);
            require(words().contains("没有 16 台"),"Badge deadline erased pending notice");
            back();starts(1,21);
            require(!words().contains("没有 16 台"),"Stale invalid number");
            require(words().contains("再按一次返回键退出")==baseline,"Exit armed by late dismissal");
            if(!baseline){verifyUndo(false);back();require(tv.isFinishing(),"Double Back no longer exits");}
        });
        check("Digit entered during error survives old notice timer",()->{
            change();waitMs(2300);number(16);waitMs(300);digit(4);waitMs(2200);
            require("4".equals(guide.numbers)&&guide.notice.isEmpty(),"Lingering notice erased digit");
            back();waitMs(1800);starts(1,21);verifyUndo(!baseline);
        });
        check("Cancel single digit pending during first frame",()->{
            number(21);digit(3);waitMs(100);player.ready();
            require("3".equals(guide.numbers)&&!words().contains("返回键看"),"Premature undo cue");
            waitMs(3000);back();waitMs(1000);starts(1,21);verifyUndo(true);
        });
        check("Uncommitted digit surviving badge expiry can be cancelled",()->{
            change();waitMs(7350);digit(4);waitMs(700);
            require("4".equals(guide.numbers),"Badge expiry deleted digit");
            back();waitMs(3100);starts(1,21);verifyUndo(false);
        });
        check("Opening the guide via touch cancels a pending hardware digit",()->{
            change();waitMs(500);digit(4);phoneTap(1200,540);waitMs(3600);starts(1,21);
            require(guide.menu&&guide.numbers.isEmpty(),"Touch left a queued digit");
            back();verifyUndo(!baseline);
        });
        check("Pending digit cancel and undo are separate operations",()->{
            change();waitMs(3500);digit(2);waitMs(900);back();starts(1,21);
            waitMs(500);verifyUndo(true);
        });
        check("Window focus loss cancels incomplete number only",()->{
            change();waitMs(3150);digit(2);tv.onWindowFocusChanged(false);
            waitMs(3600);tv.onWindowFocusChanged(true);verifyUndo(true);
        });
        check("Selecting a different channel starts a fresh undo period",()->{
            change();waitMs(6300);number(22);player.ready();waitMs(5500);
            back();starts(1,21,22,21);
        });
        check("Single tap commits after 55ms",()->{
            press(KEYCODE_DPAD_DOWN,30);waitMs(54);starts(1);waitMs(1);starts(1,2);
        });
        check("Filtered early repeat keeps the short tap guard",()->{
            long t=beginDown();waitMs(549);repeatDown(t,1);release(t,false);
            waitMs(54);starts(1);waitMs(1);starts(1,2);
        });
        check("Release at first accepted repeat commits immediately",()->{
            long t=beginDown();waitMs(550);repeatDown(t,1);starts(1);
            release(t,false);if(baseline)waitMs(55);starts(1,3);
            waitMs(1500);starts(1,3);
        });
        check("Repeated preview cancels without a delayed tune",()->{
            long t=beginDown();waitMs(550);repeatDown(t,1);
            waitMs(330);repeatDown(t,2);release(t,true);waitMs(1500);starts(1);
            require(guide.mode==Guide.PLAYING && guide.preview<0,"Preview still active");
        });
        if(!baseline) {
            check("Late repeat after lost key-up cannot advance again",()->{
                long t=beginDown();waitMs(1299);starts(1);waitMs(1);starts(1,2);
                player.ready();waitMs(100);repeatDown(t,1);release(t,false);
                waitMs(1500);starts(1,2);
            });
            check("Late release cannot commit a new hold on the same key",()->{
                long old=beginDown();waitMs(1300);starts(1,2);player.ready();
                long t=beginDown();waitMs(100);release(old,false);waitMs(450);starts(1,2);
                repeatDown(t,1);release(t,false);starts(1,2,4);
            });
            check("Late repeat while loading cannot restart a timed-out hold",()->{
                long t=holdDuringLoad();waitMs(800);starts(1,2,3,5);
                repeatDown(t,3);release(t,false);waitMs(1000);starts(1,2,3,5);
            });
            check("A new OK press has its own 800ms deadline",()->{
                beginOk();waitMs(680);long newer=beginOk();waitMs(150);
                require(!pad.active()&&!guide.menu,"Inherited old long press");
                releaseOk(newer);waitMs(1000);
                require(guide.menu&&!pad.active(),"Short OK did not open the guide");
            });
            check("Old OK release after focus loss cannot cut short a new hold",()->{
                long old=beginOk();waitMs(100);tv.onWindowFocusChanged(false);
                tv.onWindowFocusChanged(true);long newer=beginOk();waitMs(100);releaseOk(old);
                require(!guide.menu&&!pad.active(),"Delayed OK selected too early");
                waitMs(700);releaseOk(newer);
                require(pad.active()&&pad.digits().isEmpty(),"New press did not open a clean keypad");
            });
            check("Delayed long OK release cannot enter the keypad",()->{
                long old=beginOk();waitMs(850);back();long newer=beginOk();waitMs(30);releaseOk(old);
                releaseOk(newer);require(guide.menu&&!pad.active(),"Old long OK reopened keypad");
            });
            check("Back cancels loading repeats before leaving the selected station",()->{
                long t=holdDuringLoad();back();release(t,false);waitMs(1000);
                starts(1,2,3,3);player.ready();back();starts(1,2,3,3,1);
            });
            check("Guide opened during loading dismisses unconfirmed repeats",()->{
                long t=holdDuringLoad();tap(KEYCODE_DPAD_CENTER);release(t,false);waitMs(1000);
                starts(1,2,3,3);
                require(guide.menu,"Late release closed guide");
                tap(KEYCODE_DPAD_CENTER);starts(1,2,3,3);
            });
            check("A single digit during loading takes priority over a held row",()->{
                long t=holdDuringLoad();digit(2);waitMs(850);release(t,false);
                starts(1,2,3,3);digit(1);starts(1,2,3,3,21);
            });
            check("Touch keeps the guide on the last committed loading station",()->{
                long t=holdDuringLoad();phoneTap(1200,540);waitMs(900);release(t,false);
                starts(1,2,3,3);require(guide.menu,"Lost touch selection");
            });
            check("Swipe after interrupted loading hold advances one station",()->{
                long t=holdDuringLoad();tv.swipe(1);release(t,false);waitMs(1000);
                starts(1,2,3,4);
            });
        }
        check("Canceled release while loading discards repeated steps",()->{
            long t=holdDuringLoad();release(t,true);waitMs(1200);
            starts(1,2,3,baseline?5:3);
        });
        check("Loss of focus also discards a missing release",()->{
            long t=holdDuringLoad();tv.onWindowFocusChanged(false);waitMs(1500);
            tv.onWindowFocusChanged(true);release(t,false);waitMs(1200);
            starts(1,2,3,baseline?5:3);
        });
        check("Pause prevents a held selection from starting in background",()->{
            holdDuringLoad();tv.onPause();waitMs(1500);starts(1,2,3);
            tv.onResume();waitMs(1200);starts(1,2,3,baseline?5:3);
        });
        check("Release while loading starts only final target immediately",()->{
            long t=holdDuringLoad();release(t,false);starts(1,2,3,5);
            waitMs(1200);starts(1,2,3,5);
        });
        check("Missing release still tunes once if focus remains",()->{
            holdDuringLoad();waitMs(799);starts(1,2,3);waitMs(1);starts(1,2,3,5);
            waitMs(1200);starts(1,2,3,5);
        });
        check("Back and forth in 55ms keeps current channel",()->{
            tap(KEYCODE_DPAD_DOWN);waitMs(30);tap(KEYCODE_DPAD_UP);
            waitMs(1800);starts(1);
        });
        check("Four short taps 200ms apart",()->{
            burst(200,200,200);starts(1,2,5);
            player.ready();back();starts(1,2,5,1);
        });
        if (!baseline) {
            check("A short interval inside an uneven burst skips the intermediate station",()->{
                burst(240,110,180);starts(1,2,5);
                player.ready();back();starts(1,2,5,1);
            });
            check("One tap after an uneven burst keeps the normal deadline",()->{
                burst(240,110,180);player.ready();
                tap(KEYCODE_DPAD_DOWN);waitMs(54);
                require(player.starts.get(player.starts.size()-1)==5,"early single tap");
                waitMs(1);require(player.starts.get(player.starts.size()-1)==6,"late single tap");
            });
        }
        check("Four variable taps 100/170/210ms apart",()->{
            burst(100,170,210);
            if(baseline)starts(1,2,3,5);else starts(1,2,5);
            System.out.println("  Playback requests including initial station "+player.starts);
        });
        check("Left margin of 2400x1080 phone cannot select 02",()->{
            phoneTap(1200,540);waitMs(200);
            require(guide.menu,"Missing guide");phoneTap(120,434);waitMs(1000);
            require(!guide.menu,"Outside tap did not dismiss");
            if(baseline)starts(1,2);else starts(1);
        });
        check("Right margin of 2400x1080 phone closes menu",()->{
            phoneTap(1200,540);waitMs(200);phoneTap(2100,434);waitMs(1000);
            require(!guide.menu,"Outside tap did not dismiss");starts(1);
        });
        check("Left margin of 2400x1080 phone clears keypad only",()->{
            change();openPad();digit(2);phoneTap(120,434);
            require(pad.active()==baseline,"Wrong keypad visibility");starts(1,21);
            if(!baseline){waitMs(300);verifyUndo(true);}
        });
        check("Tap inside second row still selects 02",()->{
            phoneTap(1200,540);waitMs(200);phoneTap(600,434);waitMs(1000);
            require(!guide.menu,"Guide did not close");starts(1,2);
        });
        check("Three recent stations, swipe by one row both ways",()->{
            change();number(22);player.ready();tap(KEYCODE_DPAD_LEFT);
            ChannelMenu menu=read("menu",ChannelMenu.class);
            require(menu.tab()==-1&&menu.size()==3&&menu.focus()==menu.item(1),"Wrong origin");
            tv.swipe(1);require(menu.focus()==menu.item(baseline?1:2),"Wrong next row");
            tv.swipe(-1);require(menu.focus()==menu.item(1),"Wrong reverse row");
            tv.swipe(-1);require(menu.focus()==menu.item(baseline?1:0),"Wrong previous row");
            starts(1,21,22);
        });
        check("Short web outage preserves page",()->{
            number(49);player.ready();waitMs(899);
            NetworkState.lost=true;waitMs(110);NetworkState.lost=false;waitMs(3000);
            starts(1,49);require(guide.mode==Guide.PLAYING,"Lost web playback");
        });
        check("Sustained offline then restore only selected station",()->{
            number(49);player.ready();NetworkState.lost=true;waitMs(4000);
            require(guide.mode==Guide.OFFLINE,"Expected offline");
            tap(KEYCODE_DPAD_CENTER);tap(KEYCODE_DPAD_DOWN);
            NetworkState.lost=false;waitMs(900);starts(1,49,49);
            player.ready();waitMs(23000);starts(1,49,49);
            require(guide.mode==Guide.PLAYING,"Did not resume selected station");
        });
        check("Previous failure timeout cannot replace a new selection",()->{
            number(3);waitMs(19000);number(4);player.ready();waitMs(60000);
            starts(1,3,4);require(guide.mode==Guide.PLAYING,"Late timeout");
        });
        System.out.println((baseline?"BASELINE":"CANDIDATE")+" "+passed+" passed, "+failed+" failed");
        if(failed!=0)throw new AssertionError("Host regression failure");
    }
}
