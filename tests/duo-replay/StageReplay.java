package cn.xiaojing.duo;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** One local run. The WebView can only submit its own bounded progress snapshot. */
public final class StageReplay extends Activity {
    private static final String ROOT="https://appassets.androidplatform.net/assets/";
    private static final String HOME=ROOT+"pocket.html";
    private static final String POLICY="default-src 'none'; script-src 'self' 'unsafe-inline'; "+
            "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src "+ROOT+"collection/ "+ROOT+"portraits/; form-action 'none'; base-uri 'none'";
    private WebView stage;
    private volatile boolean active;
    private AtomicFile result;
    private long created;

    private final class Report {
        @JavascriptInterface public long uptime(){return SystemClock.elapsedRealtime()-created;}
        // Mirror Companion.cancel and the native request checks in askTurn.
        private int client=-1;
        @JavascriptInterface public void cancel(int id){client=id;}
        @JavascriptInterface public int currentRequest(){return client;}
        @JavascriptInterface public boolean handoff(int from,int next){
            if(from<0||from!=client||next!=from+1)return false;
            client=next;
            return true;
        }

        @JavascriptInterface public boolean save(String json){
            if(!active||json==null||json.isEmpty()||json.length()>2*1024*1024)return false;
            byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
            if(bytes.length>2*1024*1024)return false;
            FileOutputStream stream=null;
            try{
                stream=result.startWrite();
                stream.write(bytes);
                if(!active){result.failWrite(stream);return false;}
                result.finishWrite(stream);
                return true;
            }catch(IOException e){
                if(stream!=null)result.failWrite(stream);
                return false;
            }
        }
    }

    private final class Pages extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
            return true; // The sole load is initiated by the activity.
        }
        @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
            String url=request.getUrl().toString();
            if(active&&request.getMethod().equals("GET")&&url.startsWith(ROOT)){
                String path=url.substring(ROOT.length());
                if(request.isForMainFrame()?url.equals(HOME):
                        path.matches("(?:portraits/|collection/)?[a-z0-9_-]+[.](?:css|js|webp)")){
                    String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(path));
                    if(path.endsWith(".js"))mime="application/javascript";
                    try{
                        return new WebResourceResponse(mime,"UTF-8",200,"OK",
                                Collections.singletonMap("Content-Security-Policy",POLICY),getAssets().open(path));
                    }catch(IOException ignored){}
                }
            }
            return new WebResourceResponse("text/plain","UTF-8",404,"Missing",null,new ByteArrayInputStream(new byte[0]));
        }
    }

    @Override protected void onCreate(Bundle state){
        created=SystemClock.elapsedRealtime();
        super.onCreate(state);
        result=new AtomicFile(new File(getFilesDir(),"result.json"));
        WebView.setWebContentsDebuggingEnabled(false);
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
        settings.setBlockNetworkLoads(true);
        settings.setGeolocationEnabled(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        stage.setWebViewClient(new Pages());
        stage.addJavascriptInterface(new Report(),"Replay");
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        setContentView(stage);
    }

    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(!focused){if(active)stopRun();return;}
        if(active||isFinishing())return;
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController bars=getWindow().getInsetsController();
            if(bars!=null){
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            }
        }else getWindow().getDecorView().setSystemUiVisibility(5894);
        active=true;
        // An unattended run has no tap on the lower screen to focus WebView.
        // The page still requires a real focused window before it can follow.
        stage.requestFocus();
        stage.loadUrl(HOME);
    }

    private void stopRun(){
        active=false;
        stage.stopLoading();
        stage.onPause();
        finish();
    }

    @Override protected void onPause(){
        if(active)stopRun();
        super.onPause();
    }

    @Override protected void onDestroy(){
        active=false;
        if(stage.getParent()!=null)((android.view.ViewGroup)stage.getParent()).removeView(stage);
        stage.destroy();
        super.onDestroy();
    }
}
