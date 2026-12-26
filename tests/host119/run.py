"""Exercise onlyTv's own guide and key handling on a Java 17+ host.

Run python -B host119/run.py <onlyTv directory>. No Android device, SDK,
network, password or signing key is used by default. The optional --native
suite needs the local Android and Media3 jars from the build. Tests cover
state and timing. Rendering, decoding and system scheduling are simulated.
"""
from __future__ import annotations
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
PACKAGE = "cn.jiankan.livetv"

# Temporary test classes. Android UI calls without a bearing on navigation
# are inert. Delays and cancellation share a deterministic main-loop clock.
STUBS = {
"android.os.Handler": """
import java.util.*;
public class Handler {
    private static long now = 1000000L, serial;
    private static final class Event {
        final Handler owner;
        final Runnable task;
        final long at, order;
        Event(Handler h, Runnable r, long time) {
            owner=h; task=r; at=time; order=serial++;
        }
    }
    private static final PriorityQueue<Event> queue = new PriorityQueue<>(
        Comparator.comparingLong((Event e)->e.at).thenComparingLong(e->e.order));
    public Handler(Looper looper){}
    public static int pending(){return queue.size();}
    public static void reset(){ queue.clear(); now=1000000L; serial=0; }
    static long now(){ return now; }
    public boolean postAtTime(Runnable task,long at) {
        return queue.add(new Event(this,task,Math.max(now,at)));
    }
    public boolean post(Runnable task){ return postAtTime(task,now); }
    public boolean postDelayed(Runnable task,long delay){return postAtTime(task,now+delay);}
    public void removeCallbacks(Runnable r){queue.removeIf(e -> e.owner==this && e.task==r);}
    public void removeCallbacksAndMessages(Object token){
        if(token!=null) throw new AssertionError("Unsupported token");
        queue.removeIf(e -> e.owner==this);
    }
    public static void advance(long elapsed){
        if(elapsed<0)throw new AssertionError("Negative delay");
        long end=now+elapsed;
        int n=0;
        while(!queue.isEmpty() && queue.peek().at<=end) {
            if(++n>100000)throw new AssertionError("Runaway timer");
            Event e=queue.remove();
            now=e.at;
            e.task.run();
        }
        now=end;
    }
}""",
"android.os.SystemClock": """
public class SystemClock {
    public static long elapsedRealtime(){return Handler.now();}
    public static long uptimeMillis(){return Handler.now();}
}""",
"android.os.Looper": "public class Looper {public static Looper getMainLooper(){return null;}}",
"android.os.Build": "public class Build {public static class VERSION {public static int SDK_INT=33;}}",
"android.os.Bundle": "public class Bundle {}",
"android.content.SharedPreferences": """
import java.util.*;
public final class SharedPreferences {
    private final Map<String,Object> values=new HashMap<>();
    public int getInt(String key,int fallback){return (Integer)values.getOrDefault(key,fallback);}
    public long getLong(String key,long fallback){return (Long)values.getOrDefault(key,fallback);}
    public String getString(String key,String fallback){return (String)values.getOrDefault(key,fallback);}
    public Editor edit(){return new Editor();}
    public final class Editor {
        private final Map<String,Object> pending=new HashMap<>();
        public Editor putInt(String k,int v){pending.put(k,v);return this;}
        public Editor putLong(String k,long v){pending.put(k,v);return this;}
        public Editor putString(String k,String v){pending.put(k,v);return this;}
        public Editor remove(String k){pending.put(k,null);return this;}
        public void apply(){
            pending.forEach((k,v)->{if(v==null)values.remove(k);else values.put(k,v);});
        }
    }
}""",
"android.content.Context": """
public class Context {
    private final SharedPreferences prefs=new SharedPreferences();
    public static final int MODE_PRIVATE=0;
    public android.content.res.AssetManager getAssets(){return new android.content.res.AssetManager();}
    public SharedPreferences getSharedPreferences(String name,int mode){return prefs;}
    public Object getContentResolver(){return null;}
}""",
"android.content.res.AssetManager": """
import java.io.*;
public class AssetManager {
    public InputStream open(String key)throws IOException {
        return new FileInputStream(new File("app/assets",key));
    }
}""",
"android.app.Activity": """
import android.view.*;
public class Activity extends android.content.Context {
    private final Window window=new Window(this);
    private boolean finished;
    public void setVolumeControlStream(int stream){}
    public void setContentView(View v){}
    public Window getWindow(){return window;}
    public void onWindowFocusChanged(boolean focus){}
    public String getTitle(){return "onlyTv";}
    public boolean dispatchKeyEvent(KeyEvent event){return false;}
    protected void onCreate(android.os.Bundle saved){}
    protected void onPause(){}
    protected void onResume(){}
    protected void onDestroy(){}
    public void onBackPressed(){}
    public boolean isFinishing(){return finished;}
    public void finish(){finished=true;}
}""",
"android.view.Window": """
public final class Window {
    private final View decor;
    public Window(android.content.Context c){decor=new View(c);}
    public void addFlags(int f){}
    public View getDecorView(){return decor;}
}""",
"android.view.WindowManager": """
public class WindowManager {
    public static class LayoutParams {public static final int FLAG_KEEP_SCREEN_ON=128;}
}""",
"android.media.AudioManager": "public class AudioManager {public static final int STREAM_MUSIC=3;}",
"android.provider.Settings": """
public class Settings {
    public static class Global {
        public static final String ANIMATOR_DURATION_SCALE="animator_duration_scale";
        public static float getFloat(Object resolver,String key,float value){return value;}
    }
}""",
"android.animation.ValueAnimator": """
public class ValueAnimator {public static boolean areAnimatorsEnabled(){return true;}}
""",
"android.util.Log": """
public class Log {
    public static final int DEBUG=3;
    public static boolean isLoggable(String tag,int level){return false;}
    public static int d(String tag,String msg){return 0;}
}""",
"android.view.View": """
import android.content.Context;
public class View {
    public static final int OVER_SCROLL_NEVER=2, IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS=4;
    public Object parent;
    public Object getParent(){return parent;}
    public void setImportantForAccessibility(int i){}
    public static final int SYSTEM_UI_FLAG_IMMERSIVE_STICKY=1,SYSTEM_UI_FLAG_FULLSCREEN=2,
        SYSTEM_UI_FLAG_HIDE_NAVIGATION=4,SYSTEM_UI_FLAG_LAYOUT_STABLE=8,
        SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN=16,SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION=32;
    private final Context context;
    private final android.os.Handler h=new android.os.Handler(null);
    public View(Context c){context=c;}
    public Context getContext(){return context;}
    public void announceForAccessibility(CharSequence text){}
    public void setFocusable(boolean b){}
    public void setFocusableInTouchMode(boolean b){}
    public boolean isHardwareAccelerated(){return false;}
    public View getViewTreeObserver(){return this;}
    public void registerFrameCommitCallback(Runnable r){}
    public void postOnAnimation(Runnable r){h.postDelayed(r,16);}
    public void setContentDescription(String s){}
    public void setSystemUiVisibility(int f){}
    public void requestFocus(){}
    public void invalidate(){}
    public void postInvalidateOnAnimation(){}
    public void postDelayed(Runnable r,long d){h.postDelayed(r,d);}
    public void removeCallbacks(Runnable r){h.removeCallbacks(r);}
    public static int width=1280, height=720;
    public int getWidth(){return width;}
    public int getHeight(){return height;}
    protected void onDraw(android.graphics.Canvas c){}
    protected void onDetachedFromWindow(){}
    public boolean onTouchEvent(MotionEvent e){return false;}
    public boolean performClick(){return true;}
}""",
"android.widget.FrameLayout": """
public class FrameLayout extends android.view.View {
    public static class LayoutParams { public LayoutParams(int w,int h){} }
    public void addView(android.view.View v,LayoutParams l){
        if(v.parent!=null)throw new AssertionError("Duplicate view");
        v.parent=this;
    }
    public void addView(android.view.View v,int i,LayoutParams l){addView(v,l);}
    public void removeView(android.view.View v){v.parent=null;}
    public FrameLayout(android.content.Context c){super(c);}
    public void addView(android.view.View v,int width,int height){}
}""",
"android.view.KeyEvent": """
public class KeyEvent {
    public static final int ACTION_DOWN=0,ACTION_UP=1,KEYCODE_BACK=4,KEYCODE_0=7,KEYCODE_9=16,
        KEYCODE_DPAD_UP=19,KEYCODE_DPAD_DOWN=20,KEYCODE_DPAD_LEFT=21,KEYCODE_DPAD_RIGHT=22,
        KEYCODE_DPAD_CENTER=23,KEYCODE_ENTER=66,KEYCODE_MENU=82,KEYCODE_PAGE_UP=92,KEYCODE_PAGE_DOWN=93,
        KEYCODE_BUTTON_A=96,KEYCODE_ESCAPE=111,KEYCODE_NUMPAD_0=144,KEYCODE_NUMPAD_9=153,
        KEYCODE_NUMPAD_ENTER=160,KEYCODE_CHANNEL_UP=166,KEYCODE_CHANNEL_DOWN=167,KEYCODE_GUIDE=172;
    private final int action,key,repeat;
    private final long instant,down;
    public KeyEvent(long start,long time,int what,int code,int count){
        down=start;instant=time;action=what;key=code;repeat=count;
    }
    public int getAction(){return action;}
    public int getKeyCode(){return key;}
    public int getRepeatCount(){return repeat;}
    public long getDownTime(){return down;}
    public long getEventTime(){return instant;}
    public boolean isCanceled(){return false;}
}""",
"android.view.MotionEvent": """
public class MotionEvent {
    public static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_MOVE=2,ACTION_CANCEL=3;
    public float getX(){return 0;}
    public float getY(){return 0;}
    public int getAction(){return ACTION_DOWN;}
}""",
"android.graphics.Canvas": """
public class Canvas {
    public final java.util.List<String> texts=new java.util.ArrayList<>();
    public void drawText(String s,float x,float y,Paint p){texts.add(s);}
    public void drawRoundRect(float l,float t,float r,float b,float rx,float ry,Paint p){}
    public void drawRect(float l,float t,float r,float b,Paint p){}
    public void drawLine(float x1,float y1,float x2,float y2,Paint p){}
    public void drawPath(Path p,Paint paint){}
    public void drawColor(int color){}
    public void save(){}
    public void restore(){}
    public void translate(float x,float y){}
    public void scale(float x,float y){}
}""",
"android.graphics.Paint": """
public class Paint {
    public static final int ANTI_ALIAS_FLAG=1;
    public enum Align {LEFT,CENTER,RIGHT}
    public Paint(int flags){}
    public void setColor(int color){}
    public void setTextSize(float s){}
    public void setTextAlign(Align align){}
    public void setShader(Shader shader){}
    public void setTypeface(Typeface f){}
    public void setStrokeWidth(float w){}
    public float ascent(){return 0;}
    public float descent(){return 0;}
}""",
"android.graphics.Shader": "public class Shader {public enum TileMode {CLAMP}}",
"android.graphics.RadialGradient": "public class RadialGradient extends Shader {public RadialGradient(Object... args){}}",
"android.graphics.LinearGradient": "public class LinearGradient extends Shader {public LinearGradient(Object... args){}}",
"android.graphics.Typeface": "public class Typeface {public static final Typeface DEFAULT=null,DEFAULT_BOLD=null;}",
"android.graphics.Path": """
public class Path {
    public void reset(){}
    public void moveTo(float x,float y){}
    public void lineTo(float x,float y){}
    public void close(){}
}""",
PACKAGE + ".LivePlayer": """
import java.util.*;
final class LivePlayer {
    interface Listener {
        void onLoading(int page,boolean backup);
        default long remainingTuneMs() { return 0; }
        void onPlaying(int page);
        void onRestoring();
        void onFailure(boolean missing);
    }
    final List<Integer> starts=new ArrayList<>();
    private final Listener cb;
    private boolean picture, stopped;
    boolean connectionError;
    private Channels.Station target;
    LivePlayer(android.widget.FrameLayout layer,String js,Listener listener){cb=listener;}
    void prepare(Channels.Station selected){picture=false;connectionError=false;}
    void tune(Channels.Station s,int page,OpeningPlaylist p) {
        target=s;
        starts.add(s.no);
        stopped=false;
        if(s.directUrl==null)cb.onLoading(page,false);
    }
    void ready(){
        if(stopped)throw new AssertionError("No active playback");
        connectionError=false;
        picture=target.directUrl!=null;
        cb.onPlaying(picture?-1:0);
    }
    void stop(){stopped=true;picture=false;}
    void browse(Channels.Station s){}
    void foreground(){}
    void background(){}
    boolean hasNativePicture(){return picture;}
    boolean keepPicture(long elapsed){return elapsed<8000;}
    boolean automaticRetryBlocked(){return false;}
    boolean connectionLost(){return connectionError;}
    boolean preferWarm(Channels.Station s,int c){return false;}
    void resetFallback(){}
    boolean hasWarmHd(Channels.Station s){return false;}
    boolean holding(){return false;}
}
final class NetworkState {
    static boolean lost;
    static boolean offline(android.content.Context ignored){return lost;}
}
final class OpeningPlaylist {
    final String url;
    OpeningPlaylist(String s){url=s;}
    boolean matches(String s){return url.equals(s);}
    void cancel(){}
}""",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, nargs="?", default=Path.cwd())
    parser.add_argument("--baseline", action="store_true", help="Verify known 1.18 behavior before patching")
    parser.add_argument("--routes", action="store_true", help="Run the real route and reconnection logic")
    parser.add_argument("--native", action="store_true", help="Exercise the direct player frame timeout")
    args = parser.parse_args()
    root = args.root.resolve()
    sources = root / "app/src/cn/jiankan/livetv"
    core = ["TvActivity", "Channels", "ChannelMenu", "ChannelPad", "Guide", "NetworkRecovery"]
    if not args.baseline:
        core.append("TapCadence")
    stubs = STUBS.copy()
    suite = "Host119"
    libraries = []
    fixtures = []
    if args.native:
        if args.baseline or args.routes:
            parser.error("Run --native separately against the current source tree")
        import native_stubs
        suite = "Watchdog"
        core = ["DirectPlayer", "OpeningPlaylist", "LivePace", "GuardedSpeed"]
        stubs = {n: STUBS[n] for n in ("android.os.Looper", "android.os.Handler", "android.os.SystemClock")}
        stubs.update(native_stubs.STUBS)
        fixtures = [HERE.parent / "media" / (name + ".java") for name in ("Uri", "DefaultHttpDataSource", "Log")]
        libraries = [root / ".tools/android-35/android.jar", *sorted((root / ".tools/media3").glob("*.jar"))]
        if len(libraries)<2 or not libraries[0].is_file():
            parser.error("--native needs the local Android and Media3 jars from the build")
    elif args.routes:
        if args.baseline:
            parser.error("--routes requires the current source tree")
        import web_stubs
        suite = "Routes"
        del stubs[PACKAGE + ".LivePlayer"]
        stubs.update(web_stubs.STUBS)
        core.extend(["LivePlayer","GuidePage","WebRecovery","WebFallback"])
    files = [sources / (name + ".java") for name in core] + [HERE / (suite + ".java")] + fixtures
    for path in [*files, root / "app/assets/channels.tsv", root / "app/assets/screen.js"]:
        if not path.is_file():
            parser.error(f"Missing required file: {path}")
    exe = "java.exe" if os.name == "nt" else "java"
    jdk = os.environ.get("JAVA_HOME")
    java = str(Path(jdk) / "bin" / exe) if jdk else shutil.which(exe)
    if not java or not Path(java).is_file():
        parser.error("A JDK 17+ installation is required")
    with tempfile.TemporaryDirectory(prefix="onlytv-jvm-") as tmp:
        work = Path(tmp)
        for name, body in stubs.items():
            package, short = name.rsplit(".", 1)
            path = work / (name.replace(".", "/") + ".java")
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"package {package};\n{body}\n", encoding="utf-8")
            files.append(path)
        output = work / "classes"
        output.mkdir()
        release = ["--release", "8"]
        if not (Path(java).resolve().parents[1] / "lib/ct.sym").is_file():
            print("No ct.sym. Checking Java 8 source and bytecode only.", flush=True)
            release = ["-source", "8", "-target", "8", "-Xlint:-options"]
        cp = os.pathsep.join(map(str, [output, *libraries]))
        subprocess.run([java, "-m", "jdk.compiler/com.sun.tools.javac.Main",
                        "-encoding", "UTF-8", *release, "-classpath", cp, "-d", str(output),
                        *map(str, files)], check=True, cwd=root)
        subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", cp,
                        PACKAGE + "." + suite, *(["--baseline"] if args.baseline else [])],
                       check=True, cwd=root)


if __name__ == "__main__":
    main()
