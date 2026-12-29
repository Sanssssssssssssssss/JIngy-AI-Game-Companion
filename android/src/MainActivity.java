package cn.xiaojing.duo;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.*;
import java.io.*;
import java.util.Collections;

public final class MainActivity extends Activity {
    private static final String ASSETS="https://appassets.androidplatform.net/assets/";
    static final String HOME=ASSETS+"pocket.html", SHOW=ASSETS+"index.html";
    private WebView stage;
    private LowerTouch controls;
    private Companion pocket;
    private volatile boolean visible;
    private boolean requestingMic, lowerEditor, keyboardVisible;
    private int micTicket;
    private long editorGame=-1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WebView.setWebContentsDebuggingEnabled((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE)!=0);
        stage=new WebView(this);
        stage.setBackgroundColor(Color.rgb(52,42,65));
        stage.setOverScrollMode(View.OVER_SCROLL_NEVER);
        stage.setHorizontalScrollBarEnabled(false);
        stage.setVerticalScrollBarEnabled(false);
        WebSettings settings=stage.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setGeolocationEnabled(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        pocket=new Companion(this);
        stage.addJavascriptInterface(pocket,"Pocket");
        stage.setWebViewClient(new Pages());
        // Padding a WebView does not shrink its CSS viewport. Resize its parent instead.
        android.widget.FrameLayout surface=new android.widget.FrameLayout(this);
        surface.addView(stage,new android.widget.FrameLayout.LayoutParams(-1,-1));
        setContentView(surface);
        if(Build.VERSION.SDK_INT>=34 && lowerDuo()){
            controls=new LowerTouch(this);
            stage.addJavascriptInterface(controls,"LowerTouch");
        }
        editOnLowerScreen(false);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            surface.setOnApplyWindowInsetsListener((v,insets)->{
                int bottom=insets.getInsets(WindowInsets.Type.ime()).bottom;
                if(v.getPaddingBottom()!=bottom)v.setPadding(0,0,0,bottom);
                if(keyboardVisible&&bottom==0) {
                    if(lowerEditor){
                        js("document.activeElement?.blur()");
                        editOnLowerScreen(false);
                    }
                    long token=editorGame;
                    editorGame=-1;
                    if(token>=0)stage.postDelayed(()->returnToGame(token),100);
                }
                keyboardVisible=bottom>0;
                return insets;
            });
        }
        immersive();stage.loadUrl(HOME);
    }

    // Retroid routes the gamepad independently of the touchscreen and soft keyboard.
    // Leaving the focused display without a key window causes an input-dispatch ANR.
    private boolean lowerDuo(){
        return "Retroid Pocket Duo".equals(Build.MODEL)
                && getWindowManager().getDefaultDisplay().getDisplayId()==2;
    }
    private int padTarget(){
        try{return android.provider.Settings.System.getInt(getContentResolver(),"screen_focus_lock",0);}
        catch(SecurityException unavailable){return -1;}
    }
    void editOnLowerScreen(boolean editing){
        if(!lowerDuo())return;
        if(editing&&!lowerEditor)editorGame=padTarget()==0?GameReader.version():-1;
        lowerEditor=editing;
    }

    // With touch switching enabled, hand the existing PPSSPP task back after typing.
    private boolean hintsShown;
    private void suggestPadLock(){
        if(hintsShown||!lowerDuo()||padTarget()!=0)return;
        hintsShown=true;
        android.widget.Toast.makeText(this,"手柄跟着下屏跑？在双屏助手的焦点模式里选「锁定上屏」。",
                android.widget.Toast.LENGTH_LONG).show();
    }
    private void returnToGame(long token){
        if(!active()||lowerEditor||keyboardVisible||padTarget()!=0||GameReader.state(this)!=3||!dialogs.isEmpty())return;
        String pkg=GameReader.focusPackage(token);
        if(pkg==null)return;
        Intent intent=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(pkg,"org.ppsspp.ppsspp.PpssppActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try{
            android.app.ActivityOptions options=android.app.ActivityOptions.makeBasic();
            options.setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);
            startActivity(intent,options.toBundle());
        }catch(SecurityException|android.content.ActivityNotFoundException|IllegalArgumentException ignored){}
    }

    boolean foreground(){return visible;}
    boolean active(){return visible && !isDestroyed() && !isFinishing() && HOME.equals(stage.getUrl());}
    void js(String code){if(active())stage.evaluateJavascript(code,null);}
    // On a dual-display handheld the game can own input while this WebView stays visible.
    private static final java.util.Set<AlertDialog> dialogs=java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    void ifObservable(Runnable action){checkPage("window.whaleSampleMode?.()===2",action);}
    // Bind eligibility to acquisition. Closing a menu cannot promote a local still.
    void sampleMode(boolean gameWindow,java.util.function.Consumer<Boolean> action){
        if(!active() || !dialogs.isEmpty())return;
        stage.evaluateJavascript("window.whaleSampleMode?.()",v->{
            if(active() && dialogs.isEmpty() && ("2".equals(v)||"3".equals(v)||gameWindow&&"1".equals(v)))action.accept("2".equals(v));
        });
    }
    enum Delivery { BUSY, REACT, TALK }
    void ambientDelivery(java.util.function.Consumer<Delivery> result){
        if(!active()){result.accept(Delivery.BUSY);return;}
        stage.evaluateJavascript("window.whaleDelivery?.()",v->{
            if(!active()||!dialogs.isEmpty())result.accept(Delivery.BUSY);
            else if("\"react\"".equals(v))result.accept(Delivery.REACT);
            else if("\"talk\"".equals(v))result.accept(Delivery.TALK);
            else result.accept(Delivery.BUSY);
        });
    }
    String version(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(PackageManager.NameNotFoundException ignored){return "";}
    }
    private void checkPage(String condition,Runnable action){
        if(active())stage.evaluateJavascript("typeof whaleBusy==='function'&&"+condition,v->{
            if(active() && dialogs.isEmpty() && "true".equals(v))action.run();
        });
    }
    void microphone(){
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
            pocket.listen();
        else {micTicket++;requestingMic=true;requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},7);}
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] result) {
        super.onRequestPermissionsResult(code,names,result);
        if(code==7)requestingMic=false;
        final int ticket=micTicket;
        if(code==7)stage.postDelayed(()->{
            if(!active() || ticket!=micTicket)return;
            stage.evaluateJavascript("typeof micOpening!=='undefined'&&micOpening&&capturing",ok->{
                if(!"true".equals(ok)||ticket!=micTicket||!active())return;
                if(result.length==1 && result[0]==PackageManager.PERMISSION_GRANTED)pocket.listen();
                else pocket.send("error","没开话筒，也可以直接打字。");
            });
        },300);
    }
    // The system chooser pauses this activity. Keep the document here, and
    // deliver only its short display name once the lower screen has resumed.
    private static final int PICK_PSP=59;
    private int pickId;
    private Uri pickedFile;
    private String pickEvent;
    void choosePsp(int id){
        if(!active()||!lowerDuo()||id<=0||pickId!=0)return;
        pickId=id;
        try{startActivityForResult(PspLaunch.picker(),PICK_PSP);}
        catch(RuntimeException e){picked("pspError","打不开文件选择器。");}
    }
    void dropPsp(int id){
        if(id==pickId){pickId=0;pickedFile=null;pickEvent=null;}
    }
    private void picked(String type,String text){
        pickEvent="window.whaleReceive?.({type:'"+type+"',pick:"+pickId+",text:"+org.json.JSONObject.quote(text)+"})";
        if(!"pspName".equals(type)&&!"pspSent".equals(type)){pickId=0;pickedFile=null;}
        deliverPick();
    }
    private void deliverPick(){
        if(pickEvent==null||!active())return;
        js(pickEvent);pickEvent=null;
    }
    private void inspectPsp(Uri uri){
        int id=pickId;
        if(id==0)return;
        if(uri==null){picked("pspCancel","");return;}
        java.util.concurrent.CompletableFuture.supplyAsync(()->PspLaunch.title(this,uri))
            .whenComplete((name,error)->runOnUiThread(()->{
                if(id!=pickId||isFinishing()||isDestroyed())return;
                if(error!=null||name==null||name.isEmpty()){
                    picked("pspError","请选择本机的 ISO、CSO 或 PBP 游戏文件。");return;
                }
                pickedFile=uri;
                picked("pspName",name);
            }));
    }
    void playPsp(int id,String name){
        if(id<=0||id!=pickId||pickedFile==null)return;
        if(!active()||!lowerDuo()||name==null||name.isEmpty()||!PlaySessions.safe(name,56).equals(name)
                ||WatchMoment.SERIES.equals(name)||WatchMoment.VIDEO.equals(name)){
            picked("pspError","没打开游戏，换个简短的游戏名试试。");return;
        }
        editorGame=-1;
        if(!PspLaunch.open(this,pickedFile)){
            picked("pspError","没能打开 PPSSPP，先看看模拟器装好了没。");return;
        }
        // Older PPSSPP builds can just foreground their menu. Never infer
        // which game loaded from the success of startActivity().
        pocket.stop();
        picked("pspSent",name);
    }

    private String exporting;
    void exportPin(String id){
        if(exporting!=null){pocket.diagnosticNotice("先完成上一次导出。");return;}
        exporting=id;
        try{
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE,"小鲸-"+id.substring(0,8)+".zip"),58);
        }catch(RuntimeException e){exporting=null;pocket.diagnosticNotice("没有可用的文件选择器。");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==PICK_PSP){
            inspectPsp(result==RESULT_OK&&data!=null?data.getData():null);
            return;
        }
        if(code==58){
            String id=exporting;exporting=null;
            Uri uri=data==null?null:data.getData();
            if(result==RESULT_OK&&id!=null&&uri!=null&&"content".equals(uri.getScheme()))
                pocket.export(id,()->getContentResolver().openOutputStream(uri,"wt"));
            else pocket.diagnosticNotice("已取消导出。");
            return;
        }
        if(code==42 && result==RESULT_OK && data!=null && HOME.equals(stage.getUrl()))
            GameProjection.start(this,result,data);
    }
    private static boolean controller(InputEvent event){
        return event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
               event.isFromSource(InputDevice.SOURCE_CLASS_JOYSTICK) ||
               event.isFromSource(InputDevice.SOURCE_DPAD);
    }
    private static boolean controllerKey(KeyEvent event){
        int key=event.getKeyCode();
        if(controller(event) || KeyEvent.isGamepadButton(key) ||
           key>=KeyEvent.KEYCODE_DPAD_UP && key<=KeyEvent.KEYCODE_DPAD_CENTER ||
           key>=KeyEvent.KEYCODE_DPAD_UP_LEFT && key<=KeyEvent.KEYCODE_DPAD_DOWN_RIGHT)
            return true;
        // Some controllers report confirm/back as keyboard keys on the same device.
        if((event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD)!=0 || event.getDeviceId()<0)return false;
        switch(key){
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_TAB: case KeyEvent.KEYCODE_MENU:
                InputDevice device=event.getDevice();
                return device!=null && (device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
                    device.supportsSource(InputDevice.SOURCE_JOYSTICK));
            default:return false;
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        return controllerKey(event) || super.dispatchKeyEvent(event);
    }
    @Override public boolean dispatchKeyShortcutEvent(KeyEvent event){
        return controllerKey(event) || super.dispatchKeyShortcutEvent(event);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event){
        return controller(event) || super.dispatchGenericMotionEvent(event);
    }
    // Dialog windows dispatch independently of the activity, including the guide site list.
    static AlertDialog showTouchDialog(AlertDialog.Builder builder){
        AlertDialog dialog=builder.setOnKeyListener((d,key,event)->controllerKey(event)).show();
        dialogs.add(dialog);
        dialog.setOnDismissListener(dialogs::remove);
        dialog.getWindow().getDecorView().setOnGenericMotionListener((v,event)->controller(event));
        return dialog;
    }
    private void immersive() {
        if(Build.VERSION.SDK_INT>=30) {
            WindowInsetsController bars=getWindow().getInsetsController();
            if(bars!=null){
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            }
        }else getWindow().getDecorView().setSystemUiVisibility(5894);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(focused)immersive();
    }

    private final class Pages extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest req) {
            String url=req.getUrl().toString();
            return !req.isForMainFrame() || !(HOME.equals(url)||SHOW.equals(url));
        }
        @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest req) {
            Uri u=req.getUrl();
            if(u.toString().startsWith(ASSETS)){
                String path=u.toString().substring(ASSETS.length());
                if(path.matches("(?:[a-z0-9_-]+/)*[a-z0-9_-]+[.](?:html|css|js|webp)")){
                    String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(path));
                    if(path.endsWith(".js"))mime="application/javascript";
                    try{return new WebResourceResponse(mime,"UTF-8",200,"OK",
                        Collections.singletonMap("Content-Security-Policy",
                        "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' data:; connect-src "+ASSETS+"collection/ "+ASSETS+"portraits/; frame-src 'none'; form-action 'none'"),getAssets().open(path));}
                    catch(IOException ignored){}
                }
            }
            return new WebResourceResponse("text/plain","UTF-8",404,"Missing",null,new ByteArrayInputStream(new byte[0]));
        }
        @Override public void onPageStarted(WebView w,String url,android.graphics.Bitmap favicon){
            dropPsp(pickId);
            if(!HOME.equals(url)){editOnLowerScreen(false);pocket.leave();}
        }
        @Override public void onPageFinished(WebView w,String url){w.clearHistory();}
    }
    @Override public void onBackPressed(){
        stage.evaluateJavascript("(()=>{if(window.closeLocalKeys?.())return true;const d=document.querySelector('dialog[open]');if(d){d.close();return true}"+
            "if(typeof capturing!=='undefined'&&(capturing||waiting||speaking)){cancelCurrent();return true}"+
            "return false})()",handled->{
            if("true".equals(handled))return;
            if(SHOW.equals(stage.getUrl()))stage.loadUrl(HOME);else finish();
        });
    }
    void cancelMic(){micTicket++;}
    @Override protected void onResume(){
        super.onResume();visible=true;stage.onResume();immersive();
        GameProjection.foreground(this,true);GameReader.resume();pocket.resumeDiagnostics();pocket.resumeViewing();
        deliverPick();
        suggestPadLock();
        if(controls!=null)stage.post(()->{
            if(visible&&padTarget()==1&&!isFinishing())controls.attach();
        });
        js("window.whaleReceive?.({type:'resumed'});window.whaleReceive?.({type:'watch',on:"+pocket.sharing()+"})");
    }
    @Override protected void onPause(){
        editorGame=-1;
        if(controls!=null)controls.detach();
        GameProjection.foreground(this,false);GameReader.pause();
        if(active())pocket.pause(requestingMic);
        else pocket.resetInterruption();
        visible=false;stage.onPause();super.onPause();
    }
    @Override protected void onStop(){
        if(isFinishing())pocket.leave();
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(controls!=null){
            controls.detach();
            stage.removeJavascriptInterface("LowerTouch");
        }
        pocket.close();stage.stopLoading();stage.removeJavascriptInterface("Pocket");
        stage.destroy();super.onDestroy();
    }
}
