package cn.xiaojing.duo;

import android.app.Activity;
import android.graphics.PixelFormat;
import android.graphics.Region;
import android.graphics.Rect;
import android.webkit.JavascriptInterface;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import static android.view.WindowManager.LayoutParams.*;

/** Route touches inside this activity without activating the lower display. */
final class LowerTouch extends View {
    private final View target;
    private final Rect editor=new Rect();
    private boolean ready;
    // With the controller locked to the game, our touch panel is visible
    // without WebView keyboard focus. It is detached on activity pause.
    private volatile boolean panelVisible;
    @JavascriptInterface public boolean panelVisible(){return panelVisible;}
    @Override protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        panelVisible=visibility==VISIBLE&&isAttachedToWindow();
    }
    @Override protected void onDetachedFromWindow(){
        panelVisible=false;
        super.onDetachedFromWindow();
    }
    // A real tap on the editable field reaches the system IME directly. Only the
    // app's other controls use the non-focusable panel. Coordinates are CSS -> px.
    @JavascriptInterface public void editArea(int left,int top,int right,int bottom){
        target.post(()->{
            editor.set(left,top,right,bottom);
            ready=true;
            updateRegion();
        });
    }
    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){
        super.onSizeChanged(width,height,oldWidth,oldHeight);
        updateRegion();
    }
    private void updateRegion(){
        if(!isAttachedToWindow()||getWidth()==0||getRootSurfaceControl()==null)return;
        Region hit=new Region();
        if(ready){
            hit.set(0,0,getWidth(),getHeight());
            if(!editor.isEmpty()){
                getLocationOnScreen(position);
                target.getLocationOnScreen(base);
                Rect field=new Rect(editor);
                field.offset(base[0]-position[0],base[1]-position[1]);
                hit.op(field,Region.Op.DIFFERENCE);
            }
        }
        getRootSurfaceControl().setTouchableRegion(hit);
    }
    private final int[] position=new int[2],base=new int[2];
    LowerTouch(Activity host){
        super(host);
        target=host.getWindow().getDecorView();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void attach(){
        if(getParent()!=null || !target.isAttachedToWindow())return;
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(MATCH_PARENT,MATCH_PARENT,
                TYPE_APPLICATION_PANEL,FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCH_MODAL|FLAG_ALT_FOCUSABLE_IM
                |FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
        p.token=target.getWindowToken();
        p.setFitInsetsTypes(0);
        p.setTitle("Whale touch");
        try{
            getContext().getSystemService(WindowManager.class).addView(this,p);
            post(this::updateRegion);
        }
        catch(WindowManager.BadTokenException|SecurityException ignored){}
    }
    void detach(){
        panelVisible=false;
        if(getParent()!=null)getContext().getSystemService(WindowManager.class).removeViewImmediate(this);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        getLocationOnScreen(position);
        target.getLocationOnScreen(base);
        MotionEvent copy=MotionEvent.obtain(event);
        try{
            copy.offsetLocation(position[0]-base[0],position[1]-base[1]);
            target.dispatchTouchEvent(copy);
        }finally{copy.recycle();}
        return true;
    }
}
