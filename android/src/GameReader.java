package cn.xiaojing.duo;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** A user-enabled service and a currently requested read are separate lifetimes.
 * Only Companion's foreground capture worker can initiate a window screenshot. */
public final class GameReader extends AccessibilityService {
    private static volatile GameReader bound;
    private static volatile Session current;
    private static volatile boolean suspended;
    private static final long WINDOW_BASE = 1L << 60;
    private static final java.util.concurrent.atomic.AtomicLong serial =
            new java.util.concurrent.atomic.AtomicLong(WINDOW_BASE);

    private static final class Session {
        volatile long version = serial.incrementAndGet();
        volatile int window = -1;  // assigned once by the serial capture worker
    }

    @Override protected void onServiceConnected(){
        if(bound!=this)stop();
        bound=this;
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent ignored){}
    @Override public void onInterrupt(){ if(bound==this) stop(); }
    @Override public boolean onUnbind(Intent intent){ release();return super.onUnbind(intent); }
    @Override public void onDestroy(){ release();super.onDestroy(); }
    private void release(){ if(bound==this){ bound=null;stop(); } }

    static int state(MainActivity host){
        if(Build.VERSION.SDK_INT<34 || !"Retroid Pocket Duo".equals(Build.MODEL)
                || host.getDisplay()==null || host.getDisplay().getDisplayId()!=2)return 0;
        if(bound==null)return 1;
        return host.getSharedPreferences("reader",0).getBoolean("quick",false)?3:2;
    }
    static void prefer(Context c,boolean quick){
        c.getSharedPreferences("reader",0).edit().putBoolean("quick",quick).apply();
    }
    static boolean start(MainActivity host){
        int mode=state(host);
        if(mode==0)return false;
        prefer(host,true);
        if(mode==1){
            try {
                host.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch(RuntimeException e){
                Toast.makeText(host,"请在系统的无障碍设置里开启「JIngy 小鲸 · 社区版游戏伴读」。",Toast.LENGTH_LONG).show();
            }
            return false;
        }
        suspended=false;
        current=new Session();
        return true;
    }
    static void disable(Context host){
        stop();prefer(host,false);
        GameReader service=bound;
        if(service!=null)service.disableSelf();
    }
    static boolean active(){ return current!=null && bound!=null; }
    static long version(){
        Session s=current;
        return !suspended && s!=null && bound!=null?s.version:-1;
    }
    // Worker only. The game can leave display 0 without pausing the companion.
    // Use the capture lock so a late check cannot invalidate a newer frame.
    static boolean stillVisible(long version){
        if(version<WINDOW_BASE)return version>=0; // projection and QA own their tokens
        synchronized(GameReader.class){
            GameReader reader=bound;
            Session s=current;
            if(reader==null || s==null || s.version!=version || s.window<0)return false;
            try{
                if(reader.allowed(s) && reader.target()==s.window && reader.allowed(s))return true;
            }catch(RuntimeException unavailable){
                // Losing access while resolving the root also closes this frame's lifetime.
            }
            s.version=serial.incrementAndGet();
            return false;
        }
    }
    static boolean canRetry(){ return stillVisible(version()); }
    static void stop(){ current=null; }
    // Invalidate every outstanding read, even if the user returns immediately.
    static void pause(){ suspended=true; }
    static void resume(){
        if(current!=null && suspended){
            Session next=new Session();
            next.window=current.window;
            current=next;
        }
        suspended=false;
    }

    private boolean allowed(Session s){
        return !suspended && bound==this && current==s && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isDeviceLocked();
    }

    // Event filtering alone does not constrain the windows this API can access.
    // Check the top application on display 0, never search behind another app.
    private AccessibilityNodeInfo topGame(){
        List<AccessibilityWindowInfo> windows=getWindowsOnAllDisplays().get(Display.DEFAULT_DISPLAY);
        if(windows==null)return null;
        for(AccessibilityWindowInfo w:windows){
            if(w.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD)return null;
            if(w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
            if(w.getDisplayId()!=Display.DEFAULT_DISPLAY || w.isInPictureInPictureMode())return null;
            AccessibilityNodeInfo root=w.getRoot(0);
            if(root==null || root.getWindowId()!=w.getId())return null;
            String pkg=String.valueOf(root.getPackageName());
            return "org.ppsspp.ppsspp".equals(pkg)||"org.ppsspp.ppssppgold".equals(pkg)?root:null;
        }
        return null;
    }
    // Metadata only, while the user has already enabled the Duo reader.
    static ScreenSource foregroundTitle(){
        GameReader r=bound;
        try{
            if(r==null||suspended||!r.getSystemService(PowerManager.class).isInteractive()
                    ||r.getSystemService(KeyguardManager.class).isDeviceLocked())return null;
            AccessibilityNodeInfo root=r.topGame();
            AccessibilityWindowInfo window=root==null?null:root.getWindow();
            return window==null?null:ScreenSource.game(window.getTitle());
        }catch(RuntimeException lost){return null;}
    }
    private int target(){
        AccessibilityNodeInfo game=topGame();
        return game==null?-1:game.getWindowId();
    }

    // Metadata only. A keyboard dismissal must never bring back a hidden game or an old session.
    static String focusPackage(long token){
        Session s=current;
        GameReader r=bound;
        if(token<WINDOW_BASE||s==null||r==null||s.version!=token||s.window<0)return null;
        try{
            if(!r.allowed(s))return null;
            AccessibilityNodeInfo game=r.topGame();
            if(game!=null&&game.getWindowId()==s.window&&s.version==token&&r.allowed(s))
                return String.valueOf(game.getPackageName());
        }catch(RuntimeException ignored){}
        return null;
    }

    private long lastShot;
    static GameProjection.Frame frame(){return capture(-1);}
    static GameProjection.Frame sample(long expected){
        return expected>=WINDOW_BASE?capture(expected):null;
    }
    private static synchronized GameProjection.Frame capture(long expected){
        boolean passive=expected>=0;
        GameReader reader=bound;
        Session s=current;
        if(reader==null || s==null || passive && s.version!=expected)return null;
        boolean valid=false;
        try{
            // Rate limit is per window. Foreground questions can follow an idle sample.
            long wait=360-(SystemClock.elapsedRealtime()-reader.lastShot);
            if(wait>0)Thread.sleep(wait);
            if(!reader.allowed(s))return null;
            AccessibilityNodeInfo node=reader.topGame();
            int id=node==null?-1:node.getWindowId();
            if(id<0 || (s.window>=0 && id!=s.window) || !reader.allowed(s))return null;
            s.window=id;
            GameProjection.Frame result;
            try {
                AccessibilityWindowInfo window=node.getWindow();
                result=reader.read(id,s,ScreenSource.game(window==null?null:window.getTitle()));
            } catch(java.util.concurrent.TimeoutException timeout){
                result=null;
            }
            // A dropped passive still must not invalidate an in-flight answer.
            // Recheck the exact same window even on a null result or timeout.
            valid=(passive || result!=null) && reader.allowed(s) && reader.target()==id && reader.allowed(s);
            return valid?result:null;
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            return null;
        }catch(Exception unavailable){
            return null;
        }finally{
            // Never pair the previous image with a new question across a missed window.
            if(!valid)s.version=serial.incrementAndGet();
        }
    }

    private GameProjection.Frame read(int id,Session s,ScreenSource source) throws Exception{
        CompletableFuture<ScreenshotResult> shot=new CompletableFuture<>();
        lastShot=SystemClock.elapsedRealtime();
        takeScreenshotOfWindow(id,Runnable::run,new TakeScreenshotCallback(){
            @Override public void onSuccess(ScreenshotResult r){
                if(!shot.complete(r))r.getHardwareBuffer().close();
            }
            @Override public void onFailure(int error){ shot.complete(null); }
        });
        ScreenshotResult result=null;
        Bitmap gpu=null,copy=null,scaled=null;
        try{
            result=shot.get(1400,TimeUnit.MILLISECONDS);
            if(result==null || !allowed(s))return null;
            HardwareBuffer buffer=result.getHardwareBuffer();
            gpu=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
            if(gpu==null)return null;
            copy=gpu.copy(Bitmap.Config.ARGB_8888,false);
            if(copy==null)return null;
            int w=copy.getWidth(),h=copy.getHeight();
            double scale=Math.min(1,960.0/Math.max(w,h));
            scaled=Bitmap.createScaledBitmap(copy,Math.max(1,(int)Math.round(w*scale)),
                    Math.max(1,(int)Math.round(h*scale)),true);
            ByteArrayOutputStream jpeg=new ByteArrayOutputStream();
            if(!scaled.compress(Bitmap.CompressFormat.JPEG,88,jpeg))return null;
            return new GameProjection.Frame(jpeg.toByteArray(),s.version,source);
        }finally{
            if(scaled!=null&&scaled!=copy)scaled.recycle();
            if(copy!=null)copy.recycle();
            if(gpu!=null)gpu.recycle();
            // Complete the future on timeout and take ownership if the callback won the race.
            if(!shot.complete(null)){
                ScreenshotResult ready=shot.getNow(null);
                if(ready!=null)ready.getHardwareBuffer().close();
            }
        }
    }
}
