package cn.xiaojing.duo;

import android.app.Activity;
import android.graphics.*;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.*;

/** Shared lifecycle and software bitmap sampling for three-frame experiments. */
abstract class TripleBench extends Activity {
    volatile boolean stopped;
    private TextView caption;
    private final String title;
    final Probe direct,detail;

    TripleBench(String title,int buffers){
        this.title=title;
        direct=new Probe(80,48,buffers);
        detail=new Probe(320,180,buffers);
    }

    static final class AndroidDrawing implements Drawing {
        final Canvas canvas;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        AndroidDrawing(Bitmap image){canvas=new Canvas(image);}
        public void background(int argb){canvas.drawColor(argb);}
        public void color(int argb){paint.setColor(argb);}
        public void alpha(int value){paint.setAlpha(value);}
        public void font(int size,Face face){
            paint.setTextSize(size);
            paint.setTypeface(face==Face.BOLD?Typeface.DEFAULT_BOLD:
                    face==Face.MONOSPACE?Typeface.MONOSPACE:Typeface.DEFAULT);
        }
        public void center(){paint.setTextAlign(Paint.Align.CENTER);}
        public void rect(float x,float y,float r,float b){canvas.drawRect(x,y,r,b,paint);}
        public void circle(float x,float y,float radius){canvas.drawCircle(x,y,radius,paint);}
        public void text(String text,float x,float y){canvas.drawText(text,x,y,paint);}
    }

    static final class Probe {
        final int width,height;
        final Bitmap tiny;
        final Canvas canvas;
        final Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect dst;
        final int[][] buffers;
        int index;
        Probe(int w,int h,int count){
            width=w;height=h;
            tiny=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            canvas=new Canvas(tiny);dst=new Rect(0,0,w,h);
            buffers=new int[count][w*h];
        }
        int[] sample(Bitmap src){
            canvas.drawBitmap(src,null,dst,filter);
            index=buffers.length==2?index^1:(index+1)%3;
            int[] a=buffers[index];
            tiny.getPixels(a,0,width,0,0,width,height);
            for(int i=0;i<a.length;i++){
                int p=a[i];
                a[i]=((p>>16)&255)+2*((p>>8)&255)+(p&255);
            }
            return a;
        }
    }
    static final class Samples {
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

    abstract JSONObject run(Bitmap[] images)throws Exception;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        caption=new TextView(this);caption.setGravity(Gravity.CENTER);
        caption.setBackgroundColor(0xff182235);caption.setTextColor(0xffffe7b4);
        caption.setTextSize(20);caption.setText(title+"\n\n正在预热");
        setContentView(caption);
        new Thread(this::test,"vision-detail").start();
    }
    @Override protected synchronized void onStop(){stopped=true;super.onStop();finish();}
    private void show(String s){runOnUiThread(()->{if(!stopped)caption.setText(s);});}
    void progress(int kind,int total){show(title+"\n\n"+(kind+1)+" / "+total);}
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
            for(int i=0;i<3;i++)images[i]=Bitmap.createBitmap(Drawing.W,Drawing.H,Bitmap.Config.ARGB_8888);
            JSONObject result=run(images);
            save(result.toString(2));show("测量完成\n\n结果保存在 vision.json");
        }catch(Exception e){
            if(!stopped)show("测量中断\n"+e.getClass().getSimpleName());
        }finally{
            for(Bitmap image:images)if(image!=null)image.recycle();
            direct.tiny.recycle();detail.tiny.recycle();
        }
    }
}
