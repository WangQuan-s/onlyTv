package cn.jiankan.livetv;

import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class Guide extends View {
    static final int LOADING=0, PLAYING=1, ERROR=2, NO_ENGINE=3, OFFLINE=4;
    static final int ROWS=ChannelMenu.ROWS, H=73, Y=180, WIDTH=576;
    private static final String[] TABS = {"中央台","卫视","湖南台"};
    private static final int TAB_LEFT = 48, TAB_WIDTH = 480;
    static final int GOLD=0xffffd164, DARK=0xff0c1b2c, WHITE=0xfffafbff, LIGHT=0xffc4d2e2;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Channels list;
    private final ChannelMenu choices;
    private final TvActivity tv;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm",Locale.CHINA);
    private final Shader backdrop = new RadialGradient(640,250,810,0xff193f57,0xff07121f, Shader.TileMode.CLAMP);
    private final Shader panel = new LinearGradient(0,0,WIDTH,720,0xff153750,0xff081523, Shader.TileMode.CLAMP);
    private final Shader fade = new LinearGradient(WIDTH,0,WIDTH+90,0,0x80061021,0x00061021, Shader.TileMode.CLAMP);
    private final Path triangle = new Path();
    private float sy;
    private final Runnable updateClock = this::invalidate;

    int mode;
    boolean menu, badge, alternate, retrying;
    private long began;
    String notice="", numbers="";

    Guide(TvActivity tv, Channels list, ChannelMenu choices) {
        super(tv);
        this.tv = tv;
        this.list = list;
        this.choices = choices;
        setFocusable(true);
        setFocusableInTouchMode(true);
        setContentDescription(tv.getTitle() + "。上下键换台，确定键打开频道表，左键查看最近看的台。");
    }
    private boolean slowConnection() { return SystemClock.elapsedRealtime() - began >= 5000; }
    int backChannel() {
        boolean offer = mode == ERROR || mode == NO_ENGINE || (mode == LOADING && slowConnection());
        return offer && notice.isEmpty() ? choices.slowReturn() : choices.returnTo();
    }
    void connecting() {
        began = SystemClock.elapsedRealtime();
        mode = LOADING;
        badge = alternate = retrying = false;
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
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.save();
        float scale = Math.min(getWidth()/1280f,getHeight()/720f);
        c.translate((getWidth()-1280*scale)/2,(getHeight()-720*scale)/2);
        c.scale(scale,scale);
        Channels.Station ch = list.at(list.current);
        if (mode!=PLAYING) {
            c.drawColor(DARK);
            grad(c,backdrop,0,0,1280,720);
            if (!menu) {
                logo(c,640,184,1.86f);
                middle(c,ch.number()+"    "+ch.label(),640,287,50,WHITE,true);
                if (mode==LOADING) {
                    boolean slow = slowConnection();
                    middle(c,alternate ? "正在尝试备用线路" : slow ? "这个台连接较慢，请稍等" :
                        "正在连接直播",640,373,33,slow ? GOLD : LIGHT,false);
                    int phase = (int)(SystemClock.uptimeMillis()/340%3);
                    for (int i=0;i<3;i++) rect(c,611+i*23,425,11,11,6,i==phase?GOLD:0xff587186);
                    postInvalidateDelayed(340);
                } else if (mode==OFFLINE) {
                    middle(c,"网络已断开",640,370,39,GOLD,true);
                    middle(c,"连上网络后会自动播放",640,433,31,WHITE,false);
                } else {
                    middle(c,mode==NO_ENGINE?"本台需要网页播放器":"这个台暂时无法播放",640,370,37,GOLD,true);
                    middle(c,mode==NO_ENGINE?"请更新电视的网页组件，或先看其他台":
                        retrying ? "稍后会自动重试" : "请检查网络，或先看其他台",640,433,30,LIGHT,false);
                }
                int back = backChannel();
                if (back >= 0 && notice.isEmpty()) {
                    Channels.Station last = list.at(back);
                    rect(c,340,497,600,74,18,0xff1c3b50);
                    middle(c,"按返回键看  "+last.number()+"  "+last.name,640,533,32,GOLD,true);
                }
                String keys = mode==LOADING && choices.last()>=0 ? "上下键换台       确定键选台       左键看最近" :
                    mode==LOADING || mode==OFFLINE ? "上下键换台       确定键选台" :
                    "左右键重试       确定键选台       上下键换台";
                middle(c,keys,640,633,29,WHITE,true);
            } else {
                logo(c,928,272,1.65f);
                middle(c,ch.label(),928,365,41,WHITE,true);
                middle(c,mode==LOADING?"正在连接直播":mode==OFFLINE?"联网后自动播放":"暂时无法播放",928,431,30,LIGHT,false);
            }
        } else if (badge && !menu) {
            rect(c,390,40,500,86,21,0xf3091929);
            rect(c,402,52,84,62,14,GOLD);
            middle(c,ch.number(),444,82,37,DARK,true);
            middle(c,ch.label(),686,82,36,WHITE,true);
        }
        if (menu) drawList(c);
        if (!numbers.isEmpty()) {
            rect(c,1052,47,163,88,14,0xf5112339);
            middle(c,numbers,1134,90,49,GOLD,true);
        }
        if (!notice.isEmpty()) {
            rect(c,333,545,614,84,18,0xf315293f);
            middle(c,notice,640,586,32,WHITE,true);
        }
        c.restore();
    }
    String tabLabel(int group) { return group < 0 ? "最近" : TABS[group]; }
    private int startTab() { return choices.hasRecent() ? -1 : 0; }
    int tabAt(float x) {
        int column = (int)((x-TAB_LEFT)*(list.groups()-startTab())/TAB_WIDTH);
        return Math.max(startTab(),Math.min(list.groups()-1,column+startTab()));
    }
    private void drawList(Canvas c) {
        grad(c,panel,0,0,WIDTH,720);
        grad(c,fade,WIDTH,0,WIDTH+90,720);
        logo(c,72,64,.84f);
        Channels.Station current = list.at(list.current);
        start(c,mode == PLAYING ? "在看  "+current.number()+"  "+current.name : "选择频道",114,64,30,WHITE,true);
        text(c,clock.format(new Date()),524,65,28,LIGHT,false,Paint.Align.RIGHT);
        removeCallbacks(updateClock);
        postDelayed(updateClock,60000-System.currentTimeMillis()%60000);
        rect(c,TAB_LEFT,107,TAB_WIDTH,57,15,0xff081726);
        float tabWidth = (float)TAB_WIDTH/(list.groups()-startTab());
        for (int g=startTab(); g<list.groups(); g++) {
            boolean selected = g==choices.tab();
            float x = TAB_LEFT + (g-startTab())*tabWidth;
            if (selected) rect(c,x+3,110,tabWidth-6,51,12,0xff32536b);
            middle(c,tabLabel(g),x+tabWidth/2,135,29,selected?GOLD:LIGHT,selected);
        }
        for (int r=0; r<ROWS; r++) {
            int i = choices.item(r);
            if (i < 0) break;
            boolean focus = i==choices.focus();
            int y = Y + r*H + H/2;
            Channels.Station ch = list.at(i);
            if (focus) rect(c,48,y-33,TAB_WIDTH,66,13,GOLD);
            int fg = focus ? DARK : WHITE;
            int sub = focus ? 0xff433611 : LIGHT;
            middle(c,ch.number(),88,y,31,sub,true);
            start(c,ch.name,133,y,35,fg,true);
            if (!ch.detail.isEmpty()) text(c,ch.detail,481,y,28,sub,false,Paint.Align.RIGHT);
            if (i==list.current && mode==PLAYING) play(c,503,y,10,focus ? DARK:GOLD);
        }
        int length = choices.size();
        if (length > ROWS) {
            float unit = (ROWS*H-12f)/length;
            rect(c,541,Y+6,6,ROWS*H-12,3,0xff294258);
            rect(c,541,Y+6+unit*choices.firstRow(),6,ROWS*unit,3,LIGHT);
        } else if (choices.tab()<0 && length<5) {
            middle(c,"这里会记住最近看的台",288,534,27,LIGHT,false);
        }
        middle(c,"左右分类   上下选台   确定观看   返回收起",288,653,26,WHITE,true);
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
