package cn.jiankan.livetv;

import android.graphics.*;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class Guide extends View {
    static final int LOADING=0, PLAYING=1, ERROR=2, NO_ENGINE=3, OFFLINE=4;
    static final String EXIT = "再按一次返回键退出";
    static final int ROWS=ChannelMenu.ROWS, H=73, Y=180, WIDTH=576;
    private static final String[] TABS = {"中央台","卫视","湖南台"};
    private static final String[] KEYS = {"1","2","3","4","5","6","7","8","9","删除","0","观看"};
    private static final int PAD_Y=212, PAD_STEP_X=164, PAD_STEP_Y=90, KEY_W=152, KEY_H=78;
    private static final int TAB_LEFT = 48, TAB_WIDTH = 480;
    static final int GOLD=0xffffd164, DARK=0xff0c1b2c, WHITE=0xfffafbff, LIGHT=0xffc4d2e2;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Channels list;
    private final ChannelMenu choices;
    private final ChannelPad pad;
    private final TvActivity tv;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm",Locale.CHINA);
    private final Shader backdrop = new RadialGradient(640,250,810,0xff193f57,0xff07121f, Shader.TileMode.CLAMP);
    private final Shader panel = new LinearGradient(0,0,WIDTH,720,0xff123348,0xff091724, Shader.TileMode.CLAMP);
    private final Shader fade = new LinearGradient(WIDTH,0,WIDTH+30,0,0x66061021,0x00061021, Shader.TileMode.CLAMP);
    private final Path triangle = new Path();
    private float sy;
    private final Runnable updateClock = this::invalidate;
    private final Runnable loadingTick = this::invalidate;
    private boolean loadingMotion;
    private long clockMinute = -1;
    private String clockText;
    private int openPanel, lastFocus, lastTab;
    private long entered, focused;
    private float focusInset;

    int mode;
    int undo = -1;
    int preview = -1;
    boolean menu, badge, compact, alternate, retrying, showPrevious, restoring;
    private long began;
    String notice="", numbers="";

    Guide(TvActivity tv, Channels list, ChannelMenu choices, ChannelPad pad) {
        super(tv);
        this.tv = tv;
        this.list = list;
        this.choices = choices;
        this.pad = pad;
        setFocusable(true);
        setFocusableInTouchMode(true);
        setContentDescription(tv.getTitle() + "。上下键换台，确定键打开频道表，长按确定键输入台号，左键查看最近看的台。");
    }
    void clearBadge() { badge = compact = false; undo = -1; }
    long waitingMs() { return SystemClock.elapsedRealtime() - began; }
    private boolean slowConnection() { return waitingMs() >= 5000; }
    int backChannel() {
        boolean offer = mode == ERROR || mode == NO_ENGINE || (mode == LOADING && slowConnection());
        return offer && notice.isEmpty() ? choices.slowReturn() : choices.returnTo();
    }
    void connecting(boolean retry) {
        if (!retry) began = SystemClock.elapsedRealtime();
        loadingMotion = motionEnabled();
        mode = LOADING;
        clearBadge();
        showPrevious = restoring = alternate = retrying = false;
        invalidate();
    }
    private void rect(Canvas c,float x,float y,float w,float h,float radius,int color) {
        paint.setColor(color);
        c.drawRoundRect(x,y,x+w,y+h,radius,radius,paint);
    }
    private void grad(Canvas c,Shader shade,float x,float y,float r,float b) {
        paint.setColor(WHITE);
        paint.setShader(shade);
        c.drawRect(x,y,r,b,paint);
        paint.setShader(null);
    }
    private void text(Canvas c,String str,float x,float y,float size,int color,boolean bold,Paint.Align align) {
        paint.setColor(color);
        paint.setTextSize(size);
        paint.setTextAlign(align);
        paint.setTypeface(bold? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        c.drawText(str,x,y-(paint.ascent()+paint.descent())*.5f,paint);
    }
    private void middle(Canvas c,String str,float x,float y,float size,int color,boolean bold) {
        text(c,str,x,y,size,color,bold,Paint.Align.CENTER);
    }
    private void start(Canvas c,String str,float x,float y,float size,int color,boolean bold) {
        text(c,str,x,y,size,color,bold,Paint.Align.LEFT);
    }
    private void logo(Canvas c,float x,float y,float scale) {
        c.save();
        c.translate(x,y);
        c.scale(scale,scale);
        paint.setStrokeWidth(3);
        paint.setColor(GOLD);
        c.drawLine(-10,-25,0,-15,paint);
        c.drawLine(0,-15,10,-25,paint);
        rect(c,-25,-17,50,39,9,GOLD);
        rect(c,-21,-13,42,31,5,DARK);
        play(c,0,2,8,GOLD);
        c.restore();
    }
    private void play(Canvas c,float x,float y,float r,int color) {
        triangle.reset();
        triangle.moveTo(x-r*.58f,y-r);
        triangle.lineTo(x+r,y);
        triangle.lineTo(x-r*.58f,y+r);
        triangle.close();
        paint.setColor(color);
        c.drawPath(triangle,paint);
    }
    private boolean motionEnabled() {
        if (Build.VERSION.SDK_INT >= 26) return android.animation.ValueAnimator.areAnimatorsEnabled();
        try {
            return Settings.Global.getFloat(getContext().getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,1f) > 0;
        } catch (RuntimeException ignored) { return false; }
    }
    private static float remaining(long elapsed,int duration) {
        float t = Math.max(0,1f-elapsed/(float)duration);
        return t*t;
    }
    private void drawPanel(Canvas c, int next) {
        boolean opening = next != openPanel;
        if (opening && openPanel == 1) {
            removeCallbacks(updateClock);
            clockMinute = -1;
        }
        openPanel = next;
        if (next == 0) return;
        int target = next == 1 ? choices.focus() : pad.focus();
        int tab = next == 1 ? choices.tab() : 0;
        long now = SystemClock.uptimeMillis();
        if (opening || target != lastFocus || tab != lastTab) {
            boolean animate = motionEnabled();
            if (opening || !animate) entered = animate ? now : now-120;
            focused = animate ? now : now-95;
            lastFocus = target;
            lastTab = tab;
        }
        // Always draw the actual target. Repeated keys replace the small
        // expansion in place, with no queue of intermediate selections.
        float slide = 14 * remaining(now-entered,120);
        focusInset = 5 * remaining(now-focused,95);
        if (slide > 0 || focusInset > 0) postInvalidateOnAnimation();
        c.save();
        c.translate(-slide,0);
        grad(c,panel,0,0,WIDTH,720);
        grad(c,fade,WIDTH,0,WIDTH+30,720);
        logo(c,72,64,.84f);
        if (next == 1) drawList(c); else drawPad(c);
        c.restore();
    }
    private void highlight(Canvas c,float x,float y,float w,float h) {
        rect(c,x+focusInset,y+focusInset/2,w-2*focusInset,h-focusInset,13,GOLD);
    }
    private void switchHint(Canvas c,String action,int target) {
        rect(c,312,44,656,76,18,0xf5091929);
        start(c,action,340,82,29,LIGHT,false);
        start(c,station(target),480,82,34,WHITE,true);
        rect(c,756,62,2,40,1,0xff476075);
        middle(c,"返回键取消",860,82,30,GOLD,true);
    }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        // A key press or a route change must not start another chain of ticks.
        removeCallbacks(loadingTick);
        c.save();
        float scale = Math.min(getWidth()/1280f,getHeight()/720f);
        c.translate((getWidth()-1280*scale)/2,(getHeight()-720*scale)/2);
        c.scale(scale,scale);
        Channels.Station ch = list.at(list.current);
        boolean overlay = menu || pad.active();
        boolean showBadge = badge && !overlay && numbers.isEmpty() && notice.isEmpty();
        if (mode == LOADING && showPrevious) {
            if (!overlay) switchHint(c,"正在连接",list.current);
        } else if (mode!=PLAYING) {
            c.drawColor(DARK);
            grad(c,backdrop,0,0,1280,720);
            if (!overlay) {
                logo(c,640,189,1.35f);
                middle(c,ch.number()+"    "+ch.label(),640,287,50,WHITE,true);
                if (mode==LOADING) {
                    boolean slow = slowConnection();
                    middle(c,slow ? "连接较慢，请稍等" : restoring ? "正在恢复直播" : alternate ? "正在换线路" :
                        "正在连接",640,373,33,slow ? GOLD : LIGHT,false);
                    if (loadingMotion) {
                        int phase = (int)(SystemClock.uptimeMillis()/340%3);
                        for (int i=0;i<3;i++) rect(c,611+i*23,425,11,11,6,i==phase?GOLD:0xff587186);
                        postDelayed(loadingTick,340);
                    } else if (!slow) postDelayed(loadingTick,Math.max(1,began+5000-SystemClock.elapsedRealtime()));
                } else if (mode==OFFLINE) {
                    middle(c,"网络已断开",640,370,39,GOLD,true);
                    middle(c,"连上网络后会自动播放",640,433,31,WHITE,false);
                } else {
                    middle(c,mode==NO_ENGINE?"本台需要网页播放器":"这个台暂时无法播放",640,370,37,GOLD,true);
                    middle(c,mode==NO_ENGINE?"请更新电视的网页组件，或先看其他台":
                        retrying ? "稍后会自动重试" : "请检查网络，或先看其他台",640,433,30,LIGHT,false);
                }
                int back = backChannel();
                if (back >= 0 && notice.isEmpty() && numbers.isEmpty()) {
                    Channels.Station last = list.at(back);
                    rect(c,340,497,600,74,18,0xff1c3b50);
                    middle(c,"按返回键看  "+last.number()+"  "+last.name,640,533,32,GOLD,true);
                }
                String keys = mode==LOADING || mode==OFFLINE ? "上下键换台       确定键选台" :
                    "左右键重试       上下键换台       确定键选台";
                middle(c,keys,640,633,29,WHITE,true);
            } else {
                logo(c,928,272,1.65f);
                middle(c,ch.label(),928,365,41,WHITE,true);
                middle(c,mode==LOADING?"正在连接直播":mode==OFFLINE?"联网后自动播放":"暂时无法播放",928,431,30,LIGHT,false);
            }
        } else if (!overlay && preview >= 0 && preview < list.count()) {
            switchHint(c,"准备换到",preview);
        } else if (showBadge && compact && undo >= 0) {
            rect(c,772,42,448,62,16,0xf5091929);
            middle(c,"返回键看  "+station(undo),996,73,29,GOLD,true);
        } else if (showBadge) {
            rect(c,60,46,1160,74,17,0xf5091929);
            neighbour(c,80,-1);
            neighbour(c,912,1);
            rect(c,390,37,500,92,18,0xff1e3c51);
            rect(c,402,52,84,62,14,GOLD);
            middle(c,ch.number(),444,82,37,DARK,true);
            middle(c,ch.label(),686,62,33,WHITE,true);
            middle(c,undo >= 0 ? "返回键看  "+station(undo) : "确定选台  ·  长按输台号",686,103,27,GOLD,true);
        }
        drawPanel(c,pad.active() ? 2 : menu ? 1 : 0);
        if (!numbers.isEmpty()) {
            rect(c,1052,47,163,88,14,0xf5112339);
            middle(c,numbers,1134,90,49,GOLD,true);
        }
        if (EXIT.equals(notice) && mode==PLAYING && choices.previous()>=0) {
            rect(c,249,502,782,130,18,0xf3091929);
            middle(c,"按左键再按确定，回到  "+station(choices.previous()),640,540,32,GOLD,true);
            middle(c,notice,640,594,30,WHITE,true);
        } else if (!notice.isEmpty()) {
            rect(c,333,545,614,84,18,0xf315293f);
            middle(c,notice,640,586,32,WHITE,true);
        }
        c.restore();
    }
    private String station(int index) {
        Channels.Station s = list.at(index);
        return s.number()+"  "+s.name;
    }
    String stationHint() {
        return "正在看"+station(list.current)+"。上键"+station(list.stepped(-1))+
            "，下键"+station(list.stepped(1))+(undo >= 0 ? "，按返回键回到"+station(undo) : "");
    }
    private void neighbour(Canvas c,int x,int delta) {
        rect(c,x,60,76,46,11,0xff385368);
        middle(c,delta < 0 ? "上键" : "下键",x+38,82,27,WHITE,true);
        start(c,station(list.stepped(delta)),x+87,82,27,WHITE,false);
    }
    int padCell(float x,float y) {
        int dx = (int)x-TAB_LEFT, dy = (int)y-PAD_Y;
        if (dx<0 || dy<0 || dx>=3*PAD_STEP_X || dy>=4*PAD_STEP_Y ||
                dx%PAD_STEP_X>=KEY_W || dy%PAD_STEP_Y>=KEY_H) return -1;
        return dy/PAD_STEP_Y*3 + dx/PAD_STEP_X;
    }
    private String padLabel() {
        if (!pad.error().isEmpty()) return pad.error();
        if (pad.target() >= 0) return list.at(pad.target()).name;
        return pad.digits().isEmpty() ? "请输入台号" : "请再输入一位";
    }
    String padHint() {
        return pad.digits()+"，"+padLabel()+"，选中"+KEYS[pad.focus()];
    }
    private void drawPad(Canvas c) {
        start(c,"数字选台",114,64,34,WHITE,true);
        text(c,"共 "+list.count()+" 个频道",525,66,29,LIGHT,false,Paint.Align.RIGHT);
        rect(c,TAB_LEFT,108,TAB_WIDTH,85,16,0xff071727);
        middle(c,pad.digits().isEmpty() ? "–" : pad.digits(),112,149,49,GOLD,true);
        rect(c,174,127,2,47,1,0xff40586b);
        middle(c,padLabel(),350,150,32,pad.error().isEmpty()?WHITE:GOLD,true);
        for (int cell=0;cell<KEYS.length;cell++) {
            int x = TAB_LEFT + (cell%3)*PAD_STEP_X, y = PAD_Y + (cell/3)*PAD_STEP_Y;
            boolean focus = pad.focus()==cell;
            boolean watch = cell==ChannelPad.WATCH;
            if (focus) highlight(c,x,y,KEY_W,KEY_H);
            else rect(c,x,y,KEY_W,KEY_H,13,watch && pad.target()>=0 ? 0xff096c64 : 0xff224156);
            middle(c,KEYS[cell],x+KEY_W/2,y+KEY_H/2-1,watch || cell==ChannelPad.DELETE ? 34 : 45,
                    focus ? DARK : WHITE,true);
        }
        String hint = pad.digits().isEmpty() ? "慢慢输入，不限时间" :
            pad.focus()==ChannelPad.WATCH && pad.target()>=0 ? "按确定键观看  "+list.at(pad.target()).name :
            pad.focus()==ChannelPad.DELETE ? "按确定键删除一位" :
            pad.digits().equals("0") ? "再选一个数字" :
            pad.target()<0 ? "选「删除」改台号" :
            pad.digits().length()==1 ? "可再输一位，或选「观看」" : "选「观看」后按确定键";
        middle(c,hint,288,606,30,GOLD,true);
        middle(c,"方向键移动    确定输入    返回取消",288,656,28,WHITE,true);
    }
    String tabLabel(int group) { return group < 0 ? "最近" : TABS[group]; }
    private int startTab() { return choices.hasRecent() ? -1 : 0; }
    int tabAt(float x) {
        int column = (int)((x-TAB_LEFT)*(list.groups()-startTab())/TAB_WIDTH);
        return Math.max(startTab(),Math.min(list.groups()-1,column+startTab()));
    }
    private void drawList(Canvas c) {
        start(c,mode == PLAYING ? "在看  "+station(list.current) : "选择频道",114,64,30,WHITE,true);
        long now = System.currentTimeMillis();
        if (now/60000 != clockMinute) {
            clockMinute = now/60000;
            clockText = clock.format(new Date(now));
            removeCallbacks(updateClock);
            postDelayed(updateClock,60000-now%60000);
        }
        text(c,clockText,524,65,29,LIGHT,false,Paint.Align.RIGHT);
        rect(c,TAB_LEFT,161,TAB_WIDTH,2,1,0xff345064);
        float tabWidth = (float)TAB_WIDTH/(list.groups()-startTab());
        for (int g=startTab(); g<list.groups(); g++) {
            boolean selected = g==choices.tab();
            float x = TAB_LEFT + (g-startTab())*tabWidth;
            if (selected) rect(c,x+14,159,tabWidth-28,5,3,GOLD);
            middle(c,tabLabel(g),x+tabWidth/2,129,30,selected?GOLD:LIGHT,selected);
        }
        for (int r=0; r<ROWS; r++) {
            int i = choices.item(r);
            if (i < 0) break;
            boolean focus = i==choices.focus();
            int y = Y + r*H + H/2;
            Channels.Station ch = list.at(i);
            if (focus) highlight(c,TAB_LEFT,y-33,TAB_WIDTH,66);
            int fg = focus ? DARK : WHITE;
            int sub = focus ? 0xff433611 : LIGHT;
            middle(c,ch.number(),88,y,32,sub,true);
            start(c,ch.name,133,y,36,fg,true);
            boolean watching = i==list.current && mode==PLAYING;
            boolean recent = choices.tab()<0 && i==choices.previous();
            if (choices.tab()<0 && (watching || recent)) {
                String label = watching ? "正在看" : "刚才看";
                rect(c,385,y-22,122,44,11,focus ? DARK : 0xff254c63);
                middle(c,label,446,y,26,focus || recent ? GOLD : WHITE,true);
            } else {
                if (!ch.detail.isEmpty()) text(c,ch.detail,481,y,28,sub,false,Paint.Align.RIGHT);
                if (watching) play(c,503,y,10,focus ? DARK:GOLD);
            }
        }
        int length = choices.size();
        if (length > ROWS) {
            float unit = (ROWS*H-12f)/length;
            rect(c,541,Y+6,6,ROWS*H-12,3,0xff294258);
            rect(c,541,Y+6+unit*choices.firstRow(),6,ROWS*unit,3,LIGHT);
        } else if (choices.tab()<0 && length<5) {
            middle(c,"这里会记住最近看的台",288,534,27,LIGHT,false);
        }
        if (choices.tab()<0) {
            int index = choices.focus();
            String action = index==list.current && mode==PLAYING ? "继续看" :
                index==choices.previous() ? "回到" : "看";
            middle(c,"按确定"+action+"  "+station(index),288,632,29,GOLD,true);
            middle(c,"左右分类    上下选台    返回收起",288,673,28,WHITE,true);
        } else {
            middle(c,"左右分类    上下选台    返回收起",288,632,28,WHITE,true);
            middle(c,"确定观看    长按确定键输入台号",288,673,28,GOLD,true);
        }
    }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(loadingTick);
        removeCallbacks(updateClock);
        clockMinute = -1;
        openPanel = 0;
        super.onDetachedFromWindow();
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        float scale = Math.min(getWidth()/1280f,getHeight()/720f);
        float x = (e.getX()-(getWidth()-1280*scale)/2)/scale;
        float y = (e.getY()-(getHeight()-720*scale)/2)/scale;
        if (e.getAction()==MotionEvent.ACTION_DOWN) sy=y;
        if (e.getAction()==MotionEvent.ACTION_UP) {
            if (Math.abs(y-sy)>55) tv.swipe(y<sy?1:-1);
            else { performClick(); tv.tap(x,y); }
        }
        return true;
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}
