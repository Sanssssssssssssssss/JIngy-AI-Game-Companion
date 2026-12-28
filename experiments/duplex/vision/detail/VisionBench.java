package cn.xiaojing.duo;

import android.app.Activity;
import android.graphics.*;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.TextView;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import org.json.*;

/** A candidate only. No recognition or permission to comment. */
public final class VisionBench extends Activity {
    private static final int W=1920,H=1080,DEV=3;
    private static final String[] KINDS={"digit","multi","line","flash","cut","menu","ticker","scroll","intro"};
    private static final String[] METHODS={"jpeg","direct","detail"};
    private static final int[] SIZES={62,44,76,32,39,53,67,84,96};
    private static final String[] DIGITS={"98","27","50","68","43","79","08","61","35"};
    private volatile boolean stopped;
    private TextView caption;

    // Count edges shared by changed pixels. A filled rectangle has many more than narrow strokes.
    // Compare every part of the image. A broad scene change bypasses the shape filter.
    static boolean candidate(int[] a,int[] b,int width) {
        int count=0,links=0,brighter=0,left=width,right=0,first=-1,last=0;
        for(int i=0;i<a.length;i++){
            int d=a[i]-b[i];
            if(Math.abs(d)<120)continue;
            if(++count>a.length/4)return true;
            if(d>0)brighter++;
            int x=i%width;
            left=Math.min(left,x);right=Math.max(right,x);
            if(first<0)first=i/width;
            last=i/width;
            if(x>0 && Math.abs(a[i-1]-b[i-1])>=120)links++;
            if(i>=width && Math.abs(a[i-width]-b[i-width])>=120)links++;
        }
        if(count<2)return false;
        int w=right-left+1,h=last-first+1;
        if(count>=5 && count*4>=w*h*3)return false;
        if(count>=8 && links*10>=count*11)return false;
        return count<5 || links*10<count*8 || Math.min(brighter,count-brighter)*6>=count;
    }

    // State 0 precedes the event, 1 is the candidate, 2 is another look 520 ms later.
    private static void draw(Bitmap image,int kind,int style,int state){
        Canvas c=new Canvas(image);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Random r=new Random(1073L*kind+271L*style+(style<DEV?31:77531));
        boolean light=style%3==1,flat=style%3==0;
        int bg=light?0xfff6ecd7:flat?0xff16243b:0xff203d45;
        int ink=light?0xff2b3657:flat?0xffffedbc:0xffa0ffe2;
        c.drawColor(bg);
        if(!flat){
            p.setColor(light?0x1c93524e:0x2760aece);
            for(int k=0;k<180;k++){
                int x=r.nextInt(W),y=r.nextInt(H);
                c.drawRect(x,y,x+20+r.nextInt(100),y+12+r.nextInt(84),p);
            }
        }
        boolean on=state>0;
        int size=SIZES[style],x=80+r.nextInt(690),y=145+r.nextInt(820);
        p.setTextSize(size);p.setColor(ink);
        p.setTypeface(style%3==0?Typeface.DEFAULT:style%3==1?Typeface.MONOSPACE:Typeface.DEFAULT_BOLD);
        switch(kind){
        case 0:
            c.drawText("TIME  1"+DIGITS[style].charAt(on?1:0),x,y,p);break;
        case 1:
            c.drawText("HP  "+(on?181+style*23:956-style*27),x+110,y,p);break;
        case 2:
            c.drawText(on?"要去桥头等他吗？":"钥匙还在桌子上。",x,y,p);break;
        case 3:
            if(state==1)c.drawText("那边有辆车！",x+75,y,p);break;
        case 4:
            if(on)c.drawRect(20,60,W-40,H/2+style*15,p);
            c.drawText("港口",x,y,p);break;
        case 5:
            c.drawText("继续游戏",x+size,y,p);
            if(state==1||state==2&&style%3==0){
                if(style%3==0)c.drawRect(x,y-size*.7f,x+size*.55f,y,p);
                else if(style%3==1)c.drawCircle(x,y-size*.36f,size*.31f,p);
                else c.drawRect(x,y-size*.14f,x+size*5,y,p);
            }
            break;
        case 6:
            c.drawRect(x,y-size*.62f,x+(on?812:238)+(state==2&&style%2==0?36:0),y,p);
            break;
        case 7:
            int top=95+style*21+(on?375:0)+(state==2&&style%2!=0?30:0);
            c.drawRect(x+style*80,top,x+style*80+size*.33f,top+size*3,p);break;
        case 8:
            // A brief centered title fading away. An intentional confounder for short dialogue.
            if(on){
                if(state==2)p.setAlpha(72);
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("第"+(style+1)+"章   海风来信",W/2,y,p);
            }
        }
    }

    private static final class Probe {
        final int width,height;
        final Bitmap tiny;
        final Canvas canvas;
        final Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect dst;
        final int[][] buffers;
        int index;
        Probe(int w,int h){
            width=w;height=h;
            tiny=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            canvas=new Canvas(tiny);dst=new Rect(0,0,w,h);
            buffers=new int[2][w*h];
        }
        int[] sample(Bitmap src){
            canvas.drawBitmap(src,null,dst,filter);
            int[] a=buffers[index^=1];
            tiny.getPixels(a,0,width,0,0,width,height);
            for(int i=0;i<a.length;i++){
                int p=a[i];
                a[i]=((p>>16)&255)+2*((p>>8)&255)+(p&255);
            }
            return a;
        }
    }
    private static int[] legacy(Bitmap image) {
        Bitmap copy=Bitmap.createScaledBitmap(image,960,540,true);
        try{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!copy.compress(Bitmap.CompressFormat.JPEG,88,bytes))throw new IllegalStateException();
            return Reference.decode(bytes.toByteArray());
        }finally{copy.recycle();}
    }
    private static final class Samples {
        final long[] cpu,wall;
        int n;
        Samples(int frames){cpu=new long[frames];wall=new long[frames];}
        JSONObject summary()throws JSONException {
            JSONObject result=new JSONObject().put("n",n);
            for(long[] v:new long[][]{cpu,wall}){
                String label=v==cpu?"cpu":"wall";
                Arrays.sort(v,0,n);
                long sum=0;
                for(int i=0;i<n;i++)sum+=v[i];
                result.put(label+"MeanUs",sum/(n*1000.0)).put(label+"P95Us",v[(n*95+99)/100-1]/1000.0);
            }
            return result;
        }
    }

    private final Probe[] probes={null,new Probe(80,48),new Probe(320,180)};
    private int compare(int method,Bitmap[] images,Samples times) throws InterruptedException {
        int[] prev=null;
        int changes=0;
        for(int state=0;state<3;state++){
            if(stopped)throw new InterruptedException();
            long wall=SystemClock.elapsedRealtimeNanos(),cpu=Debug.threadCpuTimeNanos();
            int[] next=method==0?legacy(images[state]):probes[method].sample(images[state]);
            if(prev!=null && (method==2?candidate(next,prev,probes[2].width):!PageHistory.sameLine(next,prev)))
                changes|=state;
            if(times!=null&&state!=0){
                times.cpu[times.n]=Debug.threadCpuTimeNanos()-cpu;
                times.wall[times.n++]=SystemClock.elapsedRealtimeNanos()-wall;
            }
            prev=next;
        }
        return changes;
    }

    private JSONObject run(Bitmap[] images)throws Exception {
        int frames=2*KINDS.length*SIZES.length;
        Samples[] timing={new Samples(frames),new Samples(frames),new Samples(frames)};
        JSONArray rows=new JSONArray();
        // 36 triples per method for warm-up, development fixtures only. No per-case tuning.
        for(int j=-36;j<frames/2;j++){
            int style=j<0?(-j)%DEV:j%SIZES.length;
            int kind=j<0?(-j/DEV)%KINDS.length:j/SIZES.length;
            if(j>=0&&style==0)show("小鲸 · 细节测速\n\n"+(kind+1)+" / "+KINDS.length);
            for(int state=0;state<3;state++)draw(images[state],kind,style,state);
            JSONObject line=new JSONObject();
            for(int pass=0;pass<3;pass++){
                int method=(pass+style+kind)%3;
                int mask=compare(method,images,j<0?null:timing[method]);
                if(j>=0)line.put(METHODS[method],mask);
            }
            if(j>=0)rows.put(line.put("kind",KINDS[kind]).put("style",style).put("size",SIZES[style])
                    .put("positive",kind<5).put("holdout",style>=DEV));
        }
        JSONObject result=new JSONObject().put("status","done").put("rows",rows);
        for(int m=0;m<3;m++)result.put(METHODS[m],timing[m].summary());
        return result;
    }

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        caption=new TextView(this);caption.setGravity(Gravity.CENTER);
        caption.setBackgroundColor(0xff182235);caption.setTextColor(0xffffe7b4);
        caption.setTextSize(20);caption.setText("小鲸 · 细节测速\n\n正在预热");
        setContentView(caption);
        new Thread(this::test,"vision-detail").start();
    }
    @Override protected synchronized void onStop(){stopped=true;super.onStop();finish();}
    private void show(String s){runOnUiThread(()->{if(!stopped)caption.setText(s);});}
    private synchronized void save(String result)throws IOException{
        if(stopped)return;
        File tmp=new File(getFilesDir(),"vision.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){out.write(result.getBytes(StandardCharsets.UTF_8));}
        if(!tmp.renameTo(new File(getFilesDir(),"vision.json")))throw new IOException("publish");
    }
    private void test(){
        Bitmap[] images=new Bitmap[3];
        try{
            save("{\"status\":\"running\"}");
            for(int i=0;i<3;i++)images[i]=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
            JSONObject result=run(images);
            save(result.toString(2));show("测量完成\n\n结果保存在 vision.json");
        }catch(Exception e){
            if(!stopped)show("测量中断\n"+e.getClass().getSimpleName());
        }finally{
            for(Bitmap image:images)if(image!=null)image.recycle();
            for(Probe probe:probes)if(probe!=null)probe.tiny.recycle();
        }
    }
}
