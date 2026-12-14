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
    private SharedPreferences prefs;
    private LivePlayer player;
    private Guide guide;
    private int source;
    private long backTime;
    private static final long RETRY_HD_MS = 10 * 60 * 1000L;
    private static final String RETRY_HD_KEY = "retryHdAfter";
    private boolean active;
    private final Runnable hide = () -> { guide.badge = false; guide.notice = ""; guide.invalidate(); };
    private final Runnable closeList = () -> { guide.menu = false; guide.invalidate(); };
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
            BufferedReader in = new BufferedReader(new InputStreamReader(getAssets().open("screen.js"),"UTF-8"));
            StringBuilder script = new StringBuilder();
            for (String line; (line=in.readLine())!=null;) script.append(line).append('\n');
            in.close();
            player = new LivePlayer(layer,script.toString(),this);
        } catch (IOException e) { throw new IllegalStateException(e); }
        guide = new Guide(this,channels);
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
        tune(channels.current,0);
    }
    @Override protected void onPause() {
        active = false;
        ui.removeCallbacksAndMessages(null);
        player.stop();
        super.onPause();
    }
    private void tune(int position, int delay) {
        ui.removeCallbacksAndMessages(null);
        backTime = 0;
        guide.menu = guide.badge = false;
        guide.notice = guide.numbers = "";
        channels.select(position);
        player.prepare();
        Channels.Station selected = channels.at(position);
        // Reuse an already playing Yangshipin page instead of doing another
        // cold start just because a previous cold load needed the backup.
        source = selected.preferredPage(prefs.getInt("page"+position,0),
            position == 0 && coolingDown() && !player.hasWarmHd(selected));
        guide.mode = Guide.LOADING;
        guide.alternate = false;
        guide.invalidate();
        ui.postDelayed(start,delay);
    }
    private void startCurrent() {
        if (active) player.tune(channels.at(channels.current),source);
    }
    // A restart after an outage should not repeat the same long wait. Ignore a
    // saved deadline if the TV has set its clock back since the last viewing.
    private boolean coolingDown() {
        long remaining = prefs.getLong(RETRY_HD_KEY,0)-System.currentTimeMillis();
        return remaining > 0 && remaining <= RETRY_HD_MS;
    }
    @Override public void onLoading(int page) {
        guide.alternate = page != source;
        source = page;
        guide.mode = Guide.LOADING;
        guide.invalidate();
    }
    @Override public void onPlaying(int page) {
        guide.mode = Guide.PLAYING;
        SharedPreferences.Editor edit = prefs.edit();
        if (channels.current == 0) {
            if (channels.at(0).isHdPage(page)) edit.remove(RETRY_HD_KEY);
            else if (!coolingDown()) edit.putLong(RETRY_HD_KEY,System.currentTimeMillis()+RETRY_HD_MS);
        }
        edit.putInt("last",channels.current).putInt("page"+channels.current,page).apply();
        guide.badge = !guide.menu;
        guide.invalidate();
        if (guide.notice.isEmpty()) hideLater(4900);
    }
    @Override public void onFailure(boolean missing) {
        guide.mode = missing ? Guide.NO_ENGINE : Guide.ERROR;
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
        ui.removeCallbacks(closeList);
        ui.postDelayed(closeList,30000);
        guide.invalidate();
        guide.announceForAccessibility(channels.at(channels.cursor).label());
    }
    private void menu() {
        ui.removeCallbacks(hide);
        ui.removeCallbacks(numberDone);
        guide.notice = guide.numbers = "";
        guide.badge = false;
        guide.menu = true;
        channels.select(channels.current);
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
        if (!active || event.getAction()!=KeyEvent.ACTION_DOWN) return true;
        if (event.getRepeatCount()>0 && (!(up||down||prev||next) || event.getRepeatCount()%3!=0)) return true;
        if (back) { onBackPressed(); return true; }
        backTime = 0;
        guide.notice = "";
        if (digit>=0) {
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
                confirm(channels.cursor);
                return true;
            }
            if (more) { closeList.run(); return true; }
            if (left || right) channels.showGroup(channels.group() + (left ? -1 : 1));
            else channels.browse(up ? -1 : down ? 1 : prev ? -Guide.ROWS : Guide.ROWS);
            listTimer();
        } else if (up||down||prev||next) {
            tune(channels.stepped(up || next ? -1 : 1), 110);
        } else if ((left||right) && (guide.mode==Guide.ERROR || guide.mode==Guide.NO_ENGINE)) {
            tune(channels.current,0);
        } else if (ok || more || left || right) menu();
        return true;
    }
    void tap(float x,float y) {
        if (!guide.menu) { menu(); return; }
        if (x>500) { closeList.run(); return; }
        if (y>94 && y<165) {
            channels.showGroup(guide.tabAt(x));
            listTimer();
        } else if (y>=Guide.Y && y<Guide.Y+Guide.ROWS*Guide.H) {
            int item = channels.top(Guide.ROWS) + (int)((y-Guide.Y)/Guide.H);
            if (item < channels.limit()) confirm(item);
        }
    }
    void swipe(int direction) {
        if (guide.menu) { channels.browse(direction*3); listTimer(); }
        else tune(channels.stepped(direction),0);
    }
}
