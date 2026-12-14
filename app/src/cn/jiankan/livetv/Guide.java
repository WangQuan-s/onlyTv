package cn.jiankan.livetv;

import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class Guide extends View {
    static final int LOADING=0, PLAYING=1, ERROR=2, NO_ENGINE=3;
    static final int ROWS=6, H=73, Y=180;
    private static final String[] TABS = {"中央台","卫视","湖南台"};
    private static final int TAB_LEFT = 48, TAB_WIDTH = 407;
    static final int GOLD=0xffffd164, DARK=0xff0c1b2c, WHITE=0xfffafbff, LIGHT=0xffc4d2e2;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Channels list;
    private final TvActivity tv;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm",Locale.CHINA);
    private final Shader backdrop = new RadialGradient(640,250,810,0xff193f57,0xff07121f, Shader.TileMode.CLAMP);
    private final Shader panel = new LinearGradient(0,0,460,720,0xff132d43,0xff0a1424, Shader.TileMode.CLAMP);
    private final Shader fade = new LinearGradient(500,0,630,0,0x80061021,0x00061021, Shader.TileMode.CLAMP);
    private final Shader strip = new LinearGradient(0,510,0,720,0x00101b2b,0xed050e1a,Shader.TileMode.CLAMP);
    private final Path triangle = new Path();
    private float sy;
    private final String appName;

    int mode;
    boolean menu, badge, alternate;
    String notice="", numbers="";

    Guide(TvActivity tv, Channels list) {
        super(tv);
        this.tv = tv;
        this.list = list;
        setFocusable(true);
        setFocusableInTouchMode(true);
        appName = tv.getTitle().toString();
        setContentDescription(appName + "。按上下键换台，按确定键打开选台菜单。");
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
                logo(c,640,208,2.05f);
                middle(c,ch.number()+"    "+ch.label(),640,326,49,WHITE,true);
                if (mode==LOADING) {
                    middle(c,alternate?"正在尝试备用线路":"正在连接直播",640,409,30,LIGHT,false);
                    int phase = (int)(SystemClock.uptimeMillis()/340%3);
                    for (int i=0;i<3;i++) rect(c,611+i*23,460,11,11,6,i==phase?GOLD:0xff587186);
                    postInvalidateDelayed(340);
                } else {
                    middle(c,mode==NO_ENGINE?"电视缺少可用的网页播放器":"暂时无法播放",640,412,35,GOLD,true);
                    middle(c,mode==NO_ENGINE?"请更新系统的 Android WebView，或使用安卓电视盒":
                        "请检查网络，部分节目可能受地区或版权限制",640,478,26,LIGHT,false);
                }
                middle(c,mode==LOADING?"上下键换台       确定键选台":"左右键重试       确定键选台       上下键换台",640,625,27,WHITE,true);
            } else {
                logo(c,890,272,1.65f);
                middle(c,ch.label(),890,365,41,WHITE,true);
                middle(c,mode==LOADING?"正在连接直播":"暂时无法播放",890,431,28,LIGHT,false);
            }
        } else if (badge && !menu) {
            grad(c,strip,0,510,1280,720);
            rect(c,56,596,84,62,14,GOLD);
            middle(c,ch.number(),98,626,37,DARK,true);
            start(c,ch.label(),163,626,37,WHITE,true);
            text(c,"上下键换台    确定键选台",1222,628,27,WHITE,true,Paint.Align.RIGHT);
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
    int tabAt(float x) {
        return Math.max(0,Math.min(list.groups()-1,(int)((x-TAB_LEFT)*list.groups()/TAB_WIDTH)));
    }
    private void drawList(Canvas c) {
        grad(c,panel,0,0,500,720);
        grad(c,fade,500,0,630,720);
        logo(c,77,64,.80f);
        start(c,appName,112,64,34,WHITE,true);
        text(c,clock.format(new Date()),450,65,26,LIGHT,false,Paint.Align.RIGHT);
        rect(c,TAB_LEFT,107,TAB_WIDTH,57,15,0xff081726);
        float tabWidth = (float)TAB_WIDTH/list.groups();
        for (int g=0; g<list.groups(); g++) {
            boolean selected = g==list.group();
            float x = TAB_LEFT + g*tabWidth;
            if (selected) rect(c,x+3,110,tabWidth-6,51,12,0xff32536b);
            middle(c,TABS[g],x+tabWidth/2,135,28,selected?GOLD:LIGHT,selected);
        }
        int top = list.top(ROWS);
        for (int r=0; r<ROWS && top+r<list.limit(); r++) {
            int i = r+top;
            boolean focus = i==list.cursor;
            int y = Y + r*H + H/2;
            Channels.Station ch = list.at(i);
            if (focus) rect(c,48,y-33,407,66,13,GOLD);
            int fg = focus ? DARK : WHITE;
            int sub = focus ? 0xff433611 : LIGHT;
            middle(c,ch.number(),88,y,28,sub,true);
            start(c,ch.name,133,y,31,fg,true);
            if (!ch.detail.isEmpty()) text(c,ch.detail,412,y,24,sub,false,Paint.Align.RIGHT);
            if (i==list.current && mode==PLAYING) play(c,432,y,9,focus ? DARK:GOLD);
        }
        int length = list.limit() - list.first();
        if (length > ROWS) {
            float unit = (ROWS*H-12f)/length;
            rect(c,467,Y+6,4,ROWS*H-12,2,0xff294258);
            rect(c,467,Y+6+unit*(top-list.first()),4,ROWS*unit,2,LIGHT);
        }
        middle(c,"左右换分类    上下选台    确定观看",253,659,24,LIGHT,false);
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
