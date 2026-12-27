package cn.xiaojing.duo;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** No services, WebView, game controls, network client or stored transcript. */
public final class SkyDiveLab extends Activity {
    private static final int MINT=0xff78ebc5, LIGHT=0xfff4f9f7, MUTED=0xffb2c7ca, PANEL=0xff213e48;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private PocketVoice voice;
    private AudioManager audio;
    private volatile boolean visible;
    private boolean resumed,sky,registered;
    private long generation;
    private LabSession active;
    private TextView status,details,route;
    private Button daily,duplex,grant,test,stop;
    private final BroadcastReceiver noisy=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(active!=null&&AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()))
                abort("音频输出正在切换，已停止");
        }
    };
    private final AudioDeviceCallback devices=new AudioDeviceCallback(){
        public void onAudioDevicesAdded(AudioDeviceInfo[] items){refresh();}
        public void onAudioDevicesRemoved(AudioDeviceInfo[] items){
            for(AudioDeviceInfo d:items)
                if(active!=null&&active.removed(d.getId()))abort("耳机已断开，请重新开始");
            refresh();
        }
    };
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout row(LinearLayout parent){
        LinearLayout line=new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(line,-1,-2);return line;
    }
    private TextView label(LinearLayout parent,String text,int size,int color){
        TextView view=new TextView(this);
        view.setText(text);view.setTextSize(size);view.setTextColor(color);
        view.setPadding(dp(4),dp(4),dp(4),dp(4));view.setSaveEnabled(false);
        parent.addView(view,-1,-2);return view;
    }
    private void style(Button button,boolean selected){
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(dp(12));bg.setColor(selected?MINT:PANEL);
        button.setBackground(bg);button.setTextColor(selected?0xff0c2834:LIGHT);
    }
    private Button button(LinearLayout line,String title,View.OnClickListener listener){
        Button b=new Button(this);
        b.setAllCaps(false);b.setText(title);b.setTextSize(15);b.setOnClickListener(listener);
        b.setPadding(dp(3),0,dp(3),0);b.setMinHeight(dp(48));style(b,false);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1f);
        lp.setMargins(dp(3),dp(4),dp(3),dp(4));line.addView(b,lp);return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        voice=new PocketVoice(this);audio=getSystemService(AudioManager.class);
        LinearLayout shell=new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);shell.setBackgroundColor(0xff0c202a);
        LinearLayout header=row(shell);
        header.setPadding(dp(12),dp(4),dp(12),0);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=label(header,"小鲸  /  离线插话实验",19,LIGHT);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,2f));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        button(header,"关闭实验",v->{abort("");finish();});
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(dp(12),0,dp(12),dp(4));
        scroll.addView(body,-1,-2);
        shell.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        route=label(body,"",13,MINT);
        LinearLayout modes=row(body);
        daily=button(modes,"日常按键",v->select(false));
        duplex=button(modes,"SkyDive 本地插话",v->select(true));
        details=label(body,"",14,MUTED);
        status=label(body,"",16,LIGHT);
        status.setMaxLines(2);status.setEllipsize(TextUtils.TruncateAt.END);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        grant=button(row(body),"授权麦克风",v->{
            if(visible&&active==null)requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},1);
        });
        LinearLayout controls=row(body);
        test=button(controls,"",v->{if(sky)start();});
        test.setOnTouchListener((v,e)->{
            if(sky)return false;
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    start();break;
                case MotionEvent.ACTION_UP:
                    if(active!=null&&active.manual)active.finishPress();
                    v.performClick();break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    abort("本次录音已取消");break;
            }
            return true;
        });
        stop=button(controls,"停止测试",v->abort("本次测试已停止"));
        label(body,"仅本机识别 · 不保存录音 · 每次需要手动开始",12,MUTED);
        setContentView(shell);select(false);
    }
    private void select(boolean sky){
        abort("");
        this.sky=sky;
        style(daily,!sky);style(duplex,sky);
        details.setText(sky?"点一次播放一段示例，同时开麦。短声后继续，说「暂停」可打断。":
            "按住下方按钮说话，松开后在本页查看识别结果。");
        status.setText("等待手动开始");refresh();
    }
    private void refresh(){
        boolean mic=LabSession.permitted(this);
        boolean headset=LabSession.wired(audio,0)!=null;
        route.setText((headset?"有线耳机已连接":"请连接有线或 USB 耳机")+"   /   "+(mic?"话筒已授权":"待授权"));
        grant.setVisibility(mic?View.GONE:View.VISIBLE);
        boolean idle=active==null;
        test.setText(sky?(idle?"测试一次":"测试中"):(idle?"按住说话":"松开结束"));
        test.setEnabled(visible&&registered&&mic&&headset&&(idle||!sky));
        test.setAlpha(test.isEnabled()?1f:.45f);
        stop.setEnabled(!idle);stop.setAlpha(idle?.5f:1f);
    }
    private void start(){
        if(!visible||!registered||active!=null||!LabSession.permitted(this))return;
        AudioDeviceInfo sink=LabSession.wired(audio,0);
        if(sink==null){refresh();return;}
        boolean manual=!sky;
        long token=++generation;
        LabSession session=new LabSession(this,sink,voice,manual,()->visible,
            message->runOnUiThread(()->{if(token==generation&&active!=null&&visible)status.setText(message);}));
        active=session;status.setText(manual?"正在打开话筒":"正在准备示例");refresh();
        worker.execute(()->{
            String result=session.run();
            runOnUiThread(()->{
                if(session!=active)return;
                active=null;
                status.setText(visible?result:"");refresh();
            });
        });
    }
    private void abort(String message){
        generation++;
        LabSession old=active;active=null;
        if(old!=null)old.cancel();
        status.setText(message);refresh();
    }
    private void visibility(boolean focused){
        visible=resumed&&focused;
        if(!visible)abort("等待手动开始");
        else refresh();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(status!=null)visibility(focused);
    }
    @Override protected void onResume(){
        super.onResume();
        IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy,filter);
        audio.registerAudioDeviceCallback(devices,null);
        registered=true;resumed=true;visibility(hasWindowFocus());
    }
    @Override protected void onPause(){
        resumed=false;visibility(false);
        if(registered){audio.unregisterAudioDeviceCallback(devices);unregisterReceiver(noisy);}
        registered=false;
        super.onPause();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] result){
        super.onRequestPermissionsResult(code,permissions,result);
        status.setText(LabSession.permitted(this)?"已授权，等待手动开始":"未授权，测试未启动");
        refresh();
    }
    @Override protected void onDestroy(){
        visible=false;abort("");
        worker.execute(voice::close);worker.shutdown();
        super.onDestroy();
    }
}
