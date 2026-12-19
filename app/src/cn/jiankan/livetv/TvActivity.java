package cn.jiankan.livetv;

import android.app.Activity;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import java.io.*;

public final class TvActivity extends Activity implements LivePlayer.Listener {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Channels channels;
    private ChannelMenu menu;
    private SharedPreferences prefs;
    private LivePlayer player;
    private Guide guide;
    private int source;
    private long backTime;
    private static final long RETRY_HD_MS = 10 * 60 * 1000L;
    private static final String RETRY_HD_KEY = "retryHdAfter";
    private boolean active;
    private int heldKey;
    private boolean retryUsed;
    private final Handler network = new Handler(Looper.getMainLooper());
    private final Runnable networkCheck = new Runnable() {
        @Override public void run() {
            if (!active) return;
            boolean offline = NetworkState.offline(TvActivity.this);
            if (offline && guide.mode != Guide.OFFLINE) {
                goOffline();
            } else if (!offline && guide.mode == Guide.OFFLINE && heldKey == 0) {
                // Reconnect the chosen station, even if the cursor has moved
                // to a different row while the viewer is browsing.
                retryUsed = false;
                startCurrent();
            }
            network.postDelayed(this,offline ? 800 : 1500);
        }
    };
    private final Runnable hide = () -> { guide.badge = false; guide.notice = ""; guide.invalidate(); };
    private final Runnable closeList = () -> { player.browse(null); guide.menu = false; guide.invalidate(); };
    private final Runnable numberDone = this::chooseNumber;
    private final Runnable start = this::startCurrent;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        FrameLayout root = new FrameLayout(this);
        FrameLayout layer = new FrameLayout(this);
        root.addView(layer,-1,-1);
        prefs = getSharedPreferences("channels",MODE_PRIVATE);
        try {
            channels = new Channels(getAssets().open("channels.tsv"),prefs.getInt("last",0));
            menu = new ChannelMenu(channels,prefs.getString("recent",""),prefs.getInt("last",-1));
            BufferedReader in = new BufferedReader(new InputStreamReader(getAssets().open("screen.js"),"UTF-8"));
            StringBuilder script = new StringBuilder();
            for (String line; (line=in.readLine())!=null;) script.append(line).append('\n');
            in.close();
            player = new LivePlayer(layer,script.toString(),this);
        } catch (IOException e) { throw new IllegalStateException(e); }
        guide = new Guide(this,channels,menu);
        root.addView(guide,-1,-1);
        setContentView(root);
        guide.requestFocus();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN |
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    @Override protected void onResume() {
        super.onResume();
        active = true;
        player.foreground();
        tune(channels.current,0);
        network.postDelayed(networkCheck,1000);
    }
    @Override protected void onPause() {
        active = false;
        network.removeCallbacks(networkCheck);
        player.browse(null);
        ui.removeCallbacksAndMessages(null);
        if (isFinishing() || guide.mode != Guide.PLAYING) player.stop();
        else player.background();
        super.onPause();
    }
    @Override protected void onDestroy() {
        player.browse(null);
        player.stop();
        super.onDestroy();
    }
    private void tune(int position, int delay) {
        ui.removeCallbacksAndMessages(null);
        backTime = 0;
        heldKey = 0;
        retryUsed = false;
        guide.menu = guide.badge = false;
        guide.notice = guide.numbers = "";
        channels.select(position);
        player.prepare();
        Channels.Station selected = channels.at(position);
        // Reuse an already playing Yangshipin page instead of doing another
        // cold start just because a previous cold load needed the backup.
        source = selected.preferredPage(prefs.getInt("page"+position,0),
            position == 0 && coolingDown() && !player.hasWarmHd(selected));
        guide.connecting();
        if (delay == 0) startCurrent();
        else ui.postDelayed(start,delay);
    }
    private void startCurrent() {
        if (!active) return;
        ui.removeCallbacks(start);
        heldKey = 0;
        if (NetworkState.offline(this)) {
            goOffline();
            return;
        }
        if (guide.mode != Guide.LOADING) guide.connecting();
        player.tune(channels.at(channels.current),source);
    }
    private void goOffline() {
        ui.removeCallbacks(start);
        heldKey = 0;
        player.browse(null);
        player.stop();
        guide.mode = Guide.OFFLINE;
        guide.badge = false;
        guide.invalidate();
        guide.announceForAccessibility("网络已断开，联网后自动播放");
    }
    // A restart after an outage should not repeat the same long wait. Ignore a
    // saved deadline if the TV has set its clock back since the last viewing.
    private boolean coolingDown() {
        long remaining = prefs.getLong(RETRY_HD_KEY,0)-System.currentTimeMillis();
        return remaining > 0 && remaining <= RETRY_HD_MS;
    }
    @Override public void onLoading(int page, boolean backup) {
        if (guide.mode != Guide.LOADING) guide.connecting();
        guide.alternate = backup;
        source = page;
        guide.mode = Guide.LOADING;
        guide.invalidate();
    }
    @Override public void onPlaying(int page) {
        if (!active) return;
        guide.mode = Guide.PLAYING;
        SharedPreferences.Editor edit = prefs.edit();
        if (channels.current == 0 && page >= 0) {
            if (channels.at(0).isHdPage(page)) edit.remove(RETRY_HD_KEY);
            else if (!coolingDown()) edit.putLong(RETRY_HD_KEY,System.currentTimeMillis()+RETRY_HD_MS);
        }
        if (page >= 0) edit.putInt("page"+channels.current,page);
        edit.putInt("last",channels.current).putString("recent",menu.remember(channels.current)).apply();
        guide.badge = !guide.menu;
        guide.invalidate();
        if (android.util.Log.isLoggable("OnlyTvTiming",android.util.Log.DEBUG)) {
            final int channel = channels.current;
            Runnable report = () -> {
                if (active && channels.current == channel && guide.mode == Guide.PLAYING)
                    android.util.Log.d("OnlyTvTiming","shown " + SystemClock.elapsedRealtime()
                        + " " + (channel+1) + (page < 0 ? " native" : " web"));
            };
            if (Build.VERSION.SDK_INT >= 29 && guide.isHardwareAccelerated())
                guide.getViewTreeObserver().registerFrameCommitCallback(report);
            else guide.postOnAnimation(() -> guide.postOnAnimation(report));
        }
        if (guide.notice.isEmpty()) hideLater(2900);
    }
    @Override public void onFailure(boolean missing) {
        if (!active) return;
        if (NetworkState.offline(this)) {
            goOffline();
            return;
        }
        guide.mode = missing ? Guide.NO_ENGINE : Guide.ERROR;
        guide.retrying = !missing && !retryUsed;
        if (guide.retrying) {
            retryUsed = true;
            ui.postDelayed(start,4500);
        }
        guide.badge = false;
        guide.invalidate();
    }
    private void hideLater(int ms) {
        ui.removeCallbacks(hide);
        ui.postDelayed(hide, ms);
    }
    private void notice(String value) {
        guide.badge = false;
        guide.notice = value;
        guide.invalidate();
        hideLater(2200);
    }
    private void listTimer() {
        if (guide.mode == Guide.PLAYING) player.browse(channels.at(menu.focus()));
        ui.removeCallbacks(closeList);
        ui.postDelayed(closeList,30000);
        guide.invalidate();
        Channels.Station focus = channels.at(menu.focus());
        guide.announceForAccessibility(guide.tabLabel(menu.tab())+"，"+focus.number()+"，"+focus.label()
            +(focus.no == channels.current+1 && guide.mode == Guide.PLAYING ? "，正在看" : ""));
    }
    private void menu(boolean recent) {
        ui.removeCallbacks(hide);
        ui.removeCallbacks(numberDone);
        guide.notice = guide.numbers = "";
        guide.badge = false;
        guide.menu = true;
        menu.open(recent);
        listTimer();
    }
    private void chooseNumber() {
        ui.removeCallbacks(numberDone);
        if (guide.numbers.isEmpty()) return;
        int n = Integer.parseInt(guide.numbers);
        guide.numbers = "";
        if (n<1 || n>channels.count()) notice("请输入 1 到 " + channels.count() + " 之间的台号");
        else tune(n-1,0);
    }
    private void confirm(int channel) {
        ui.removeCallbacks(closeList);
        if (channel == channels.current && (guide.mode == Guide.PLAYING || guide.mode == Guide.LOADING))
            closeList.run();
        else tune(channel,0);
    }
    @Override public void onBackPressed() {
        if (!guide.numbers.isEmpty()) {
            guide.numbers = "";
            ui.removeCallbacks(numberDone);
            guide.invalidate();
        } else if (guide.menu) {
            ui.removeCallbacks(closeList);
            closeList.run();
        } else if (guide.mode != Guide.PLAYING && guide.backChannel() >= 0) {
            tune(guide.backChannel(),0);
        } else {
            long now = SystemClock.elapsedRealtime();
            if (backTime!=0 && now-backTime<2200) finish();
            else { backTime = now; notice("再按一次返回键退出"); }
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        int digit = key>=KeyEvent.KEYCODE_0 && key<=KeyEvent.KEYCODE_9 ? key-KeyEvent.KEYCODE_0 :
            key>=KeyEvent.KEYCODE_NUMPAD_0 && key<=KeyEvent.KEYCODE_NUMPAD_9 ? key-KeyEvent.KEYCODE_NUMPAD_0 : -1;
        boolean ok = key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER ||
            key==KeyEvent.KEYCODE_NUMPAD_ENTER || key==KeyEvent.KEYCODE_BUTTON_A;
        boolean up = key==KeyEvent.KEYCODE_DPAD_UP, down = key==KeyEvent.KEYCODE_DPAD_DOWN;
        boolean left = key==KeyEvent.KEYCODE_DPAD_LEFT, right = key==KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean prev = key==KeyEvent.KEYCODE_PAGE_UP || key==KeyEvent.KEYCODE_CHANNEL_UP;
        boolean next = key==KeyEvent.KEYCODE_PAGE_DOWN || key==KeyEvent.KEYCODE_CHANNEL_DOWN;
        boolean back = key==KeyEvent.KEYCODE_BACK || key==KeyEvent.KEYCODE_ESCAPE;
        boolean more = key==KeyEvent.KEYCODE_MENU || key==KeyEvent.KEYCODE_GUIDE;
        if (!ok&&!up&&!down&&!left&&!right&&!prev&&!next&&!back&&!more&&digit<0)
            return super.dispatchKeyEvent(event);
        if (!active) return true;
        if (event.getAction()==KeyEvent.ACTION_UP && key==heldKey) {
            startCurrent();
            return true;
        }
        if (event.getAction()!=KeyEvent.ACTION_DOWN) return true;
        if (event.getRepeatCount()>0 && (!(up||down||prev||next) || event.getRepeatCount()%3!=0)) return true;
        if (back) { onBackPressed(); return true; }
        backTime = 0;
        guide.notice = "";
        if (digit>=0) {
            player.browse(null);
            guide.menu = false;
            guide.badge = false;
            guide.numbers += digit;
            ui.removeCallbacks(numberDone);
            if (guide.numbers.length()>=2) chooseNumber();
            else { guide.invalidate(); ui.postDelayed(numberDone,1800); }
            return true;
        }
        if (ok && !guide.numbers.isEmpty()) { chooseNumber(); return true; }
        ui.removeCallbacks(numberDone);
        guide.numbers = "";
        if (guide.menu) {
            if (ok) {
                confirm(menu.focus());
                return true;
            }
            if (more) { closeList.run(); return true; }
            if (left || right) menu.show(menu.tab() + (left ? -1 : 1));
            else menu.move(up ? -1 : down ? 1 : prev ? -Guide.ROWS : Guide.ROWS);
            listTimer();
        } else if (up||down||prev||next) {
            boolean holding = event.getRepeatCount()>0;
            // A missing key-up on some remotes still commits the last choice.
            tune(channels.stepped(up || next ? -1 : 1), holding ? 800 : 110);
            if (holding) heldKey = key;
        } else if ((left||right) && (guide.mode==Guide.ERROR || guide.mode==Guide.NO_ENGINE)) {
            tune(channels.current,0);
        } else if (ok || more || left || right) menu(left);
        return true;
    }
    void tap(float x,float y) {
        if (!guide.menu) { menu(false); return; }
        if (x>Guide.WIDTH) { closeList.run(); return; }
        if (y>94 && y<165) {
            menu.show(guide.tabAt(x));
            listTimer();
        } else if (y>=Guide.Y && y<Guide.Y+Guide.ROWS*Guide.H) {
            int item = menu.item((int)((y-Guide.Y)/Guide.H));
            if (item >= 0) confirm(item);
        }
    }
    void swipe(int direction) {
        if (guide.menu) { menu.move(direction*3); listTimer(); }
        else tune(channels.stepped(direction),0);
    }
}
