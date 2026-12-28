package cn.xiaojing.duo;

import android.app.Activity;
import android.graphics.*;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** CPU bitmaps only. No system capture, media, device identifiers or input files. */
public final class VisionBench extends Activity {
    private static final int W=1920, H=1080, WARM=6, N=30;
    private static final String[] CASES={"menu","dialogue","caption","digit","cut","ticker"};
    private static final String[] LABELS={"菜单光标","游戏台词","短字幕","单个数字","镜头切换","状态条"};
    private TextView text;
    private volatile boolean stopped;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        text=new TextView(this);
        text.setGravity(Gravity.CENTER);
        text.setBackgroundColor(0xff182235);
        text.setTextColor(0xffffe7b4);
        text.setTextSize(18);
        text.setLineSpacing(5,1.1f);
        text.setText("正在准备合成画面");
        setContentView(text);
        new Thread(this::runBench,"vision-cpu").start();
    }
    @Override protected synchronized void onStop(){
        stopped=true;
        super.onStop();
        finish();
    }
    private void show(String message) {
        runOnUiThread(()->{if(!stopped)text.setText(message);});
    }
    private synchronized void publish(String json) throws Exception {
        if(stopped)return;
        File file=new File(getFilesDir(),"vision.json"), tmp=new File(getFilesDir(),"vision.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){
            out.write(json.getBytes(StandardCharsets.UTF_8));
        }
        if(!tmp.renameTo(file))throw new java.io.IOException("publish");
    }
    private void runBench() {
        try {
            publish("{\"status\":\"running\"}");
            // On some ART builds the hot loops speed up sharply during the second scene.
            // Exercise the same code paths before measurement, then counterbalance scene order.
            String[] primer={"menu","dialogue","caption"};
            show("小鲸 · 画面测速\n\n正在预热三条处理路径");
            for(String scene:primer)measure(scene,0);
            JSONArray rows=new JSONArray(),control=new JSONArray();
            for(int pass=0;pass<2;pass++){
                for(int j=0;j<CASES.length;j++){
                    if(stopped)return;
                    int i=pass==0?CASES.length-1-j:j;
                    show("小鲸 · 画面测速\n\n"+(pass==0?"逆序测量":"正序复核")+"   "+(j+1)+" / "+CASES.length
                            +"   "+LABELS[i]+"\n\n仅用内存中的合成画面");
                    (pass==0?rows:control).put(i,measure(CASES[i],pass));
                }
            }
            JSONObject result=new JSONObject().put("status","done").put("width",W).put("height",H)
                    .put("primerFrames",primer.length*(WARM+N)).put("warmup",WARM).put("samples",N)
                    .put("unit","us").put("cases",rows).put("control",control);
            publish(result.toString(2));
            JSONObject sample=rows.getJSONObject(2);
            StringBuilder summary=new StringBuilder("测量完成 · 字幕场景\n\n单帧 CPU 用时\n");
            for(String name:new String[]{"current","direct","band"})
                summary.append(String.format(Locale.ROOT,"%s   %.3f ms\n",name,
                        sample.getJSONObject(name).getDouble("cpuMean")/1000));
            show(summary+"\n全部结果保存在 vision.json");
        } catch(Exception e) {
            if(stopped)return;
            String reason=e.getClass().getSimpleName();
            try{publish("{\"status\":\"failed\",\"type\":\""+reason+"\"}");}catch(Exception ignored){}
            show("测量未完成\n"+reason);
        } finally {
            runOnUiThread(()->getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        }
    }

    // Two states per fixture. Render outside the timing window, with a textured backdrop.
    private static Bitmap frame(String kind,boolean b) {
        Bitmap image=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(image);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        for(int y=0;y<H;y+=24)for(int x=0;x<W;x+=24){
            int v=(x*17+y*31+(x/48)*(y/48))&63;
            p.setColor(kind.equals("cut")&&b&&y<660 ?
                    Color.rgb(190+v,180+v,140+v) : Color.rgb(26+v,58+v,86+v));
            c.drawRect(x,y,x+24,y+24,p);
        }
        p.setColor(0xff152337);
        c.drawRect(120,750,1800,1020,p);
        p.setColor(0xffffe9bf);p.setTextSize(62);
        if(kind.equals("menu")){
            c.drawText("继续游戏       读取进度       设置",360,900,p);
            if(b)c.drawRect(280,870,316,908,p);
        }else if(kind.equals("ticker")){
            c.drawRect(340,850,b?1250:650,910,p);
        }else if(kind.equals("digit")){
            c.drawText(b?"剩余时间   18":"剩余时间   19",360,900,p);
        }else if(kind.equals("dialogue")){
            c.drawText(b?"灯塔那边有人在等。":"先去桥头看看吧。",240,865,p);
            c.drawText(b?"记得把地图带上。":"钥匙还在你手里吗？",240,956,p);
        }else if(kind.equals("caption")&&b){
            p.setTextSize(48);
            c.drawText("桥上的那辆车又回来了。",688,926,p);
        }
        return image;
    }

    // GameReader's scale limit, interpolation and JPEG quality after the software copy.
    private static byte[] jpeg(Bitmap src) {
        Bitmap scaled=Bitmap.createScaledBitmap(src,960,540,true);
        try{
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(!scaled.compress(Bitmap.CompressFormat.JPEG,88,out))throw new IllegalStateException();
            return out.toByteArray();
        }finally{scaled.recycle();}
    }
    private static final class Thumb {
        final int top, rows;
        final Bitmap image;
        final Canvas canvas;
        final Rect bounds;
        final Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
        final int[][] keys={new int[3840],new int[3840]};
        int index;
        Thumb(int top,int rows) {
            this.top=top;this.rows=rows;
            image=Bitmap.createBitmap(80,rows,Bitmap.Config.ARGB_8888);
            canvas=new Canvas(image);
            // Clip the same 80x48 sampling grid. Do not resize a cropped strip independently.
            bounds=new Rect(0,-top,80,48-top);
        }
        int[] sample(Bitmap src) {
            canvas.drawBitmap(src,null,bounds,filter);
            int[] key=keys[index^=1];
            image.getPixels(key,80*top,80,0,0,80,rows);
            for(int i=80*top;i<80*(top+rows);i++){
                int p=key[i];
                key[i]=((p>>16)&255)+2*((p>>8)&255)+(p&255);
            }
            return key;
        }
    }
    private static final class Timing {
        final long[] wall=new long[N],cpu=new long[N];
        int tp,fp,fn,tn;
        long w,c;
        void start(){w=SystemClock.elapsedRealtimeNanos();c=Debug.threadCpuTimeNanos();}
        void end(int i){
            long cost=Debug.threadCpuTimeNanos()-c,elapsed=SystemClock.elapsedRealtimeNanos()-w;
            if(i>=0){cpu[i]=cost;wall[i]=elapsed;}
        }
        void score(boolean truth,boolean hit){
            if(truth){if(hit)tp++;else fn++;}
            else if(hit)fp++;else tn++;
        }
        JSONObject stats(boolean detection)throws JSONException {
            JSONObject out=new JSONObject();
            summarize(out,"cpu",cpu);
            summarize(out,"wall",wall);
            if(detection)out.put("tp",tp).put("fp",fp).put("miss",fn).put("tn",tn);
            return out;
        }
        void summarize(JSONObject out,String name,long[] values)throws JSONException {
            long sum=0;
            for(long v:values)sum+=v;
            Arrays.sort(values);
            out.put(name+"Mean",sum/(N*1000.0))
               .put(name+"P50",(values[N/2-1]+values[N/2])/2000.0)
               .put(name+"P95",values[(N*95+99)/100-1]/1000.0);
        }
    }
    private JSONObject measure(String name,int pass) throws Exception {
        Bitmap[] images={frame(name,false),frame(name,true)};
        Thumb full=new Thumb(0,48),band=new Thumb(32,13);
        StillGate gate=new StillGate();
        Timing current=new Timing(),encode=new Timing(),signature=new Timing(),direct=new Timing(),strip=new Timing();
        int[] oldJpg=null,oldFull=null;
        int totalBytes=0;
        boolean positive=!name.equals("menu")&&!name.equals("ticker");
        try{
            for(int k=0;k<WARM+N;k++){
                if(stopped)throw new InterruptedException();
                int i=k-WARM;
                Bitmap src=images[(k/3)%2];
                boolean truth=positive&&k%3==0;
                // Rotate the order. Each path compares with its own previous frame.
                for(int r=0;r<3;r++){
                    // The fixture toggles every third frame. Rotate across toggles too.
                    int op=(k+k/3+r+pass)%3;
                    if(op==0){
                        current.start();
                        encode.start();
                        byte[] bytes=jpeg(src);
                        encode.end(i);
                        signature.start();
                        int[] key=Reference.decode(bytes);
                        if(key==null)throw new IllegalStateException();
                        boolean hit=!PageHistory.sameLine(key,oldJpg);
                        signature.end(i);
                        current.end(i);
                        oldJpg=key;
                        if(i>=0){current.score(truth,hit);totalBytes+=bytes.length;}
                    }else if(op==1){
                        direct.start();
                        int[] key=full.sample(src);
                        boolean hit=!PageHistory.sameLine(key,oldFull);
                        direct.end(i);
                        oldFull=key;
                        if(i>=0)direct.score(truth,hit);
                    }else{
                        strip.start();
                        boolean hit=gate.subtitle(band.sample(src));
                        strip.end(i);
                        if(i>=0)strip.score(truth,hit);
                    }
                }
                // Identical previous-frame pair for the full and local direct comparisons.
                gate.wake();
                gate.observe(oldFull,k,true);
            }
        }finally{
            for(Bitmap b:images)b.recycle();
            full.image.recycle();band.image.recycle();
        }
        return new JSONObject().put("scene",name).put("jpegBytesMean",totalBytes/N)
                .put("encode",encode.stats(false)).put("signature",signature.stats(false))
                .put("current",current.stats(true)).put("direct",direct.stats(true)).put("band",strip.stats(true));
    }
}
