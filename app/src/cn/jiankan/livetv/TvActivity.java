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
    private ChannelPad pad;
    private OpeningPlaylist opening;
    private void cancelOpening() {
        if (opening != null) opening.cancel();
        opening = null;
    }
    private void prepareOpening(Channels.Station selected) {
        if (opening != null && opening.matches(selected.directUrl)) return;
        cancelOpening();
        if (selected.directUrl != null && !NetworkState.offline(this))
            opening = new OpeningPlaylist(selected.directUrl);
    }
    private static final int HOLD_OK_MS = 800;
    private static final int EXIT_MS = 4000;
    private int confirmKey;
    private boolean returning;
    private int source;
    private long backTime;
    private static final long RETRY_HD_MS = 10 * 60 * 1000L;
    private static final String RETRY_HD_KEY = "retryHdAfter";
    private boolean active;
    private int heldKey;
    private int previewKey, pending = -1;
    private final Runnable commit = this::commitPreview;
    private final Runnable reveal = this::showPreview;

    private void previewLog(String event) {
        if (android.util.Log.isLoggable("OnlyTvTiming",android.util.Log.DEBUG))
            android.util.Log.d("OnlyTvTiming",event);
    }
    private void showPreview() {
        if (pending < 0) return;
        guide.preview = pending;
        guide.invalidate();
        guide.announceForAccessibility("准备换到"+channels.at(pending).label()+"，返回键取消");
    }
    private void stopPreview() {
        ui.removeCallbacks(reveal);
        ui.removeCallbacks(commit);
        previewKey = 0;
        pending = guide.preview = -1;
        guide.invalidate();
    }
    private void cancelPreview() {
        if (pending < 0) return;
        stopPreview();
        cancelOpening();
        previewLog("cancel preview");
    }
    private void commitPreview() {
        if (pending < 0) return;
        if (!active || guide.mode != Guide.PLAYING || channels.current == pending) {
            cancelPreview();
            return;
        }
        int choice = pending;
        stopPreview();  // Keep the selected manifest for tune().
        previewLog("commit "+channels.at(choice).no);
        tune(choice,0);
    }
    // While a key is held the decoder stays on the programme being watched.
    // Delay only the label for a single tap so it doesn't flash before loading.
    private void stepPreview(int key, int direction, boolean repeating) {
        int from = pending < 0 ? channels.current : pending;
        pending = Channels.wrap(from+direction,channels.count());
        previewKey = key;
        previewLog("preview "+channels.at(pending).no);
        if (repeating || pending == channels.current) cancelOpening();
        else prepareOpening(channels.at(pending));
        if (guide.preview >= 0) showPreview();
        else if (from == channels.current) {
            ui.removeCallbacks(reveal);
            ui.postDelayed(reveal,160);
        }
        ui.removeCallbacks(commit);
        ui.postDelayed(commit,1300); // Remotes sometimes lose key-up.
    }
    private int repeatKey;
    private long repeatAfter;
    private boolean retryUsed;
    private long offlineSince = -1;
    private final Handler network = new Handler(Looper.getMainLooper());
    private final Runnable networkCheck = new Runnable() {
        @Override public void run() {
            if (!active) return;
            boolean offline = NetworkState.offline(TvActivity.this);
            // Wi-Fi handovers can briefly report no active network. Keep
            // decoded video and the existing buffer during that interval.
            if (offline && guide.mode == Guide.PLAYING && player.hasNativePicture()) {
                long now = SystemClock.elapsedRealtime();
                if (offlineSince < 0) {
                    offlineSince = now;
                    if (android.util.Log.isLoggable("OnlyTvTiming",android.util.Log.DEBUG))
                        android.util.Log.d("OnlyTvTiming","signal grace");
                }
                if (player.keepPicture(now-offlineSince)) {
                    network.postDelayed(this,250);
                    return;
                }
            }
            offlineSince = -1;
            if (offline && guide.mode != Guide.OFFLINE) {
                goOffline();
            } else if (!offline && guide.mode == Guide.OFFLINE && heldKey == 0) {
                // Reconnect the chosen station, even if the cursor has moved
                // to a different row while the viewer is browsing.
                retryUsed = false;
                startCurrent();
            }
            network.postDelayed(this,offline ? 800 : 1000);
        }
    };
    private final Runnable hide = () -> { guide.clearBadge(); guide.notice = ""; guide.invalidate(); };
    private final Runnable longConfirm = this::openPad;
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
            // Start the saved station's manifest while inflating the TV UI.
            prepareOpening(channels.at(channels.current));
            menu = new ChannelMenu(channels,prefs.getString("recent",""),prefs.getInt("last",-1));
            BufferedReader in = new BufferedReader(new InputStreamReader(getAssets().open("screen.js"),"UTF-8"));
            StringBuilder script = new StringBuilder();
            for (String line; (line=in.readLine())!=null;) script.append(line).append('\n');
            in.close();
            player = new LivePlayer(layer,script.toString(),this);
        } catch (IOException e) { throw new IllegalStateException(e); }
        pad = new ChannelPad(channels);
        guide = new Guide(this,channels,menu,pad);
        root.addView(guide,-1,-1);
        setContentView(root);
        guide.requestFocus();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            repeatKey = 0;
            cancelPreview();
            cancelConfirm();
        }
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
        cancelPreview();
        cancelOpening();
        cancelConfirm();
        pad.close();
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
        tune(position,delay,false);
    }
    private void tune(int position, int delay, boolean undo) {
        cancelPreview();
        ui.removeCallbacksAndMessages(null);
        confirmKey = 0;
        returning = undo;
        pad.close();
        backTime = 0;
        heldKey = 0;
        retryUsed = false;
        guide.menu = false;
        guide.notice = guide.numbers = "";
        channels.select(position);
        offlineSince = -1;
        Channels.Station selected = channels.at(position);
        // A held direction only loads the final choice on release.
        if (delay > 75) cancelOpening();
        else prepareOpening(selected);
        player.prepare(selected);
        // Reuse an already playing Yangshipin page instead of doing another
        // cold start just because a previous cold load needed the backup.
        source = selected.preferredPage(prefs.getInt("page"+selected.savedId(),0),
            selected.no == 1 && coolingDown() && !player.hasWarmHd(selected));
        guide.connecting();
        guide.showPrevious = player.holding();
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
        OpeningPlaylist request = opening;
        opening = null;
        player.tune(channels.at(channels.current),source,request);
    }
    private void goOffline() {
        cancelPreview();
        cancelOpening();
        ui.removeCallbacks(start);
        heldKey = 0;
        player.browse(null);
        player.stop();
        guide.showPrevious = false;
        guide.mode = Guide.OFFLINE;
        guide.clearBadge();
        guide.invalidate();
        guide.announceForAccessibility("网络已断开，联网后自动播放");
    }
    // A restart after an outage should not repeat the same long wait. Ignore a
    // saved deadline if the TV has set its clock back since the last viewing.
    private boolean coolingDown() {
        long remaining = prefs.getLong(RETRY_HD_KEY,0)-System.currentTimeMillis();
        return remaining > 0 && remaining <= RETRY_HD_MS;
    }
    @Override public void onRestoring() {
        cancelPreview();
        guide.connecting();
        guide.restoring = true;
    }
    @Override public void onLoading(int page, boolean backup) {
        cancelPreview();
        guide.showPrevious = guide.restoring = false;
        if (guide.mode != Guide.LOADING) guide.connecting();
        guide.alternate = backup;
        source = page;
        guide.mode = Guide.LOADING;
        guide.invalidate();
    }
    @Override public void onPlaying(int page) {
        if (!active) return;
        guide.showPrevious = guide.restoring = false;
        guide.mode = Guide.PLAYING;
        SharedPreferences.Editor edit = prefs.edit();
        Channels.Station selected = channels.at(channels.current);
        if (selected.no == 1 && page >= 0) {
            if (selected.isHdPage(page)) edit.remove(RETRY_HD_KEY);
            else if (!coolingDown()) edit.putLong(RETRY_HD_KEY,System.currentTimeMillis()+RETRY_HD_MS);
        }
        if (page >= 0) edit.putInt("page"+selected.savedId(),page);
        // Only the last station that actually showed a picture is a safe
        // return target. Read it before updating the recently watched list.
        int previous = returning ? -1 : menu.returnTo();
        returning = false;
        edit.putInt("last",selected.savedId()).putString("recent",menu.remember(channels.current)).apply();
        guide.clearBadge();
        if (!guide.menu && !pad.active() && guide.notice.isEmpty() && guide.numbers.isEmpty()) {
            guide.badge = true;
            guide.undo = previous;
            hideLater(previous >= 0 ? 8000 : 5000);
            guide.announceForAccessibility(guide.stationHint());
        }
        guide.invalidate();
        if (android.util.Log.isLoggable("OnlyTvTiming",android.util.Log.DEBUG)) {
            final int channel = channels.current;
            Runnable report = () -> {
                if (active && channels.current == channel && guide.mode == Guide.PLAYING)
                    android.util.Log.d("OnlyTvTiming","shown " + SystemClock.elapsedRealtime()
                        + " " + selected.no + (page < 0 ? " native" : " web"));
            };
            if (Build.VERSION.SDK_INT >= 29 && guide.isHardwareAccelerated())
                guide.getViewTreeObserver().registerFrameCommitCallback(report);
            else guide.postOnAnimation(() -> guide.postOnAnimation(report));
        }
    }
    @Override public void onFailure(boolean missing) {
        cancelPreview();
        if (!active) return;
        if (NetworkState.offline(this)) {
            goOffline();
            return;
        }
        guide.showPrevious = guide.restoring = false;
        guide.mode = missing ? Guide.NO_ENGINE : Guide.ERROR;
        guide.retrying = !missing && !retryUsed;
        if (guide.retrying) {
            retryUsed = true;
            ui.postDelayed(start,4500);
        }
        guide.clearBadge();
        guide.invalidate();
    }
    private void hideLater(int ms) {
        ui.removeCallbacks(hide);
        ui.postDelayed(hide, ms);
    }
    private void notice(String value) {
        guide.clearBadge();
        guide.notice = value;
        guide.invalidate();
        hideLater(Guide.EXIT.equals(value) ? EXIT_MS : 2200);
    }
    private void listTimer() {
        if (guide.mode == Guide.PLAYING) player.browse(channels.at(menu.focus()));
        ui.removeCallbacks(closeList);
        ui.postDelayed(closeList,30000);
        guide.invalidate();
        Channels.Station focus = channels.at(menu.focus());
        guide.announceForAccessibility(guide.tabLabel(menu.tab())+"，"+focus.number()+"，"+focus.label()
            +(focus == channels.at(channels.current) && guide.mode == Guide.PLAYING ? "，正在看" : ""));
    }
    private void menu(boolean recent) {
        ui.removeCallbacks(hide);
        ui.removeCallbacks(numberDone);
        guide.notice = guide.numbers = "";
        guide.clearBadge();
        guide.menu = true;
        menu.open(recent);
        listTimer();
    }
    private void chooseNumber() {
        ui.removeCallbacks(numberDone);
        if (guide.numbers.isEmpty()) return;
        int n = Integer.parseInt(guide.numbers);
        guide.numbers = "";
        int target = channels.indexOfNumber(n);
        if (target < 0) notice(channels.invalidNumber(n));
        else tune(target,0);
    }
    private void confirm(int channel) {
        ui.removeCallbacks(closeList);
        if (channel == channels.current && (guide.mode == Guide.PLAYING || guide.mode == Guide.LOADING))
            closeList.run();
        else tune(channel,0);
    }
    private void cancelConfirm() {
        confirmKey = 0;
        ui.removeCallbacks(longConfirm);
    }
    private void openPad() {
        if (!active || confirmKey == 0) return;
        cancelConfirm(); // The eventual key-up must not enter a digit.
        ui.removeCallbacks(closeList);
        ui.removeCallbacks(numberDone);
        ui.removeCallbacks(hide);
        player.browse(null);
        guide.menu = false;
        guide.clearBadge();
        guide.numbers = guide.notice = "";
        pad.open();
        guide.invalidate();
        guide.announceForAccessibility("输入台号。方向键选数字，确定键输入，选观看后按确定。返回键取消。当前选中 1");
    }
    private void closePad() {
        player.browse(null);
        pad.close();
        guide.invalidate();
    }
    private void padResult(int target) {
        if (target >= 0) {
            pad.close();
            confirm(target);
        } else {
            int choice = pad.target();
            // Use the same bounded page preparation as the guide while
            // waiting for Watch. It never confirms a number on its own.
            if (guide.mode == Guide.PLAYING)
                player.browse(choice >= 0 && pad.digits().length()==2 ? channels.at(choice) : null);
            guide.invalidate();
            guide.announceForAccessibility(guide.padHint());
        }
    }
    @Override public void onBackPressed() {
        cancelConfirm();
        if (pending >= 0) {
            cancelPreview();
        } else if (pad.active()) {
            closePad();
        } else if (!guide.numbers.isEmpty()) {
            guide.numbers = "";
            ui.removeCallbacks(numberDone);
            guide.invalidate();
        } else if (guide.menu) {
            ui.removeCallbacks(closeList);
            closeList.run();
        } else if (guide.mode == Guide.PLAYING && guide.badge && guide.undo >= 0) {
            tune(guide.undo,0,true);
        } else if (guide.mode != Guide.PLAYING && guide.backChannel() >= 0) {
            tune(guide.backChannel(),0,true);
        } else {
            long now = SystemClock.elapsedRealtime();
            if (Guide.EXIT.equals(guide.notice) && backTime!=0 && now-backTime<EXIT_MS) finish();
            else { backTime = now; notice(Guide.EXIT); }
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
        if (ok && event.getAction() == KeyEvent.ACTION_UP) {
            if (key != confirmKey) return true;
            if (!event.isCanceled() && event.getEventTime()-event.getDownTime() >= HOLD_OK_MS) {
                openPad();
            } else {
                cancelConfirm();
                if (event.isCanceled()) return true;
                if (guide.menu) confirm(menu.focus());
                else menu(false);
            }
            return true;
        }
        if (event.getAction()==KeyEvent.ACTION_UP && key==repeatKey) repeatKey = 0;
        if (event.getAction()==KeyEvent.ACTION_UP && key==previewKey && pending>=0) {
            if (event.isCanceled()) cancelPreview();
            else {
                previewKey = 0;
                ui.removeCallbacks(commit);
                ui.removeCallbacks(reveal);
                ui.postDelayed(commit,55);
            }
            return true;
        }
        if (event.getAction()==KeyEvent.ACTION_UP && key==heldKey) {
            startCurrent();
            return true;
        }
        if (event.getAction()!=KeyEvent.ACTION_DOWN) return true;
        // Users can pause with a finger on the remote. Filter only hardware
        // repeats, never separate taps. A keypad press always moves one cell.
        if (event.getRepeatCount()>0) {
            if (pad.active() || key!=repeatKey || event.getEventTime()<repeatAfter) return true;
            repeatAfter = event.getEventTime() + (guide.menu ? 240 : 330);
        } else {
            repeatKey = !pad.active() && (up||down||prev||next) ? key : 0;
            repeatAfter = event.getEventTime()+550;
        }
        if (!ok) cancelConfirm();
        if (back) { onBackPressed(); return true; }
        if (!up && !down && !prev && !next) cancelPreview();
        backTime = 0;
        guide.notice = "";
        if (pad.active()) {
            if (more) { closePad(); return true; }
            if (ok) padResult(pad.press());
            else if (digit>=0) padResult(pad.digit(digit));
            else {
                pad.move(left ? -1 : right ? 1 : 0,up || prev ? -1 : down || next ? 1 : 0);
                padResult(-1);
            }
            return true;
        }
        if (digit>=0) {
            player.browse(null);
            guide.menu = false;
            guide.clearBadge();
            guide.numbers += digit;
            ui.removeCallbacks(numberDone);
            if (guide.numbers.length()>=2) chooseNumber();
            else { guide.invalidate(); ui.postDelayed(numberDone,1800); }
            return true;
        }
        if (ok && !guide.numbers.isEmpty()) { chooseNumber(); return true; }
        if (ok) {
            // Some TV remotes send no repeated key events, only down/up.
            // Defer short press until release so the guide never flashes.
            if (confirmKey == 0) {
                confirmKey = key;
                ui.postAtTime(longConfirm,event.getDownTime()+HOLD_OK_MS);
                if (guide.menu) listTimer();
            }
            return true;
        }
        ui.removeCallbacks(numberDone);
        guide.numbers = "";
        if (guide.menu) {
            if (more) { closeList.run(); return true; }
            if (left || right) menu.show(menu.tab() + (left ? -1 : 1));
            else menu.move(up ? -1 : down ? 1 : prev ? -Guide.ROWS : Guide.ROWS);
            listTimer();
        } else if (up||down||prev||next) {
            boolean holding = event.getRepeatCount()>0;
            int direction = up || next ? -1 : 1;
            if (guide.mode == Guide.PLAYING) {
                stepPreview(key,direction,holding);
                return true;
            }
            tune(channels.stepped(direction), holding ? 800 : 75);
            if (holding) heldKey = key;
        } else if ((left||right) && (guide.mode==Guide.ERROR || guide.mode==Guide.NO_ENGINE)) {
            tune(channels.current,0);
        } else if (more || left || right) menu(left);
        return true;
    }
    void tap(float x,float y) {
        cancelPreview();
        cancelConfirm();
        if (pad.active()) {
            int cell = guide.padCell(x,y);
            if (cell >= 0) padResult(pad.press(cell));
            else if (x>Guide.WIDTH) closePad();
            return;
        }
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
        cancelPreview();
        cancelConfirm();
        if (pad.active()) return;
        if (guide.menu) { menu.move(direction*3); listTimer(); }
        else tune(channels.stepped(direction),0);
    }
}
