package cn.xiaojing.duo;

import android.graphics.Bitmap;
import android.os.Debug;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import org.json.*;
import static cn.xiaojing.duo.Detail.*;

/** A candidate only. No recognition or permission to comment. */
public final class VisionBench extends TripleBench {
    private static final String[] METHODS={"jpeg","direct","detail"};
    private final Probe[] probes={null,direct,detail};
    public VisionBench(){super("小鲸 · 细节测速",2);}

    private static int[] legacy(Bitmap image) {
        Bitmap copy=Bitmap.createScaledBitmap(image,960,540,true);
        try{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!copy.compress(Bitmap.CompressFormat.JPEG,88,bytes))throw new IllegalStateException();
            return Reference.decode(bytes.toByteArray());
        }finally{copy.recycle();}
    }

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

    @Override JSONObject run(Bitmap[] images)throws Exception {
        int frames=2*KINDS.length*SIZES.length;
        Samples[] timing={new Samples(frames),new Samples(frames),new Samples(frames)};
        JSONArray rows=new JSONArray();
        // 36 triples per method for warm-up, development fixtures only. No per-case tuning.
        for(int j=-36;j<frames/2;j++){
            int style=j<0?(-j)%DEV:j%SIZES.length;
            int kind=j<0?(-j/DEV)%KINDS.length:j/SIZES.length;
            if(j>=0&&style==0)progress(kind,KINDS.length);
            for(int state=0;state<3;state++)draw(new AndroidDrawing(images[state]),kind,style,state);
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
}
