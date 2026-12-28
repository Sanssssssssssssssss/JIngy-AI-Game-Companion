package cn.xiaojing.duo;

import android.graphics.Bitmap;
import android.os.Debug;
import android.os.SystemClock;
import org.json.*;
import static cn.xiaojing.duo.Detail.candidate;

public final class VisionBench extends TripleBench {
    private static final String[] paths={"direct","detail","line","pulse","spaced"};
    public VisionBench(){super("小鲸 · 字幕测速",3);}
    private volatile boolean following;

    private int compare(int method,Bitmap[] images,Samples times)throws InterruptedException {
        Probe probe=method==0?direct:detail;
        int[] a=probe.sample(images[0]),b=null;
        boolean hit=false;
        for(int state=1;state<=2;state++){
            if(stopped)throw new InterruptedException();
            long wall=SystemClock.elapsedRealtimeNanos(),cpu=Debug.threadCpuTimeNanos();
            int[] next=probe.sample(images[state]);
            if(state==1){
                b=next;
                hit=method==0?!PageHistory.sameLine(a,b):method==1?candidate(a,b,320):Flash.line(a,b,null,320);
            }else if(method>=3){
                hit=hit && Flash.line(a,b,next,320,method==4);
            }else{
                // Charge the continuous two-frame baselines for comparing B to C too.
                following=method==0?!PageHistory.sameLine(b,next):
                        method==1?candidate(b,next,320):Flash.line(b,next,null,320);
            }
            if(times!=null){
                times.cpu[times.n]=Debug.threadCpuTimeNanos()-cpu;
                times.wall[times.n++]=SystemClock.elapsedRealtimeNanos()-wall;
            }
        }
        return hit?1:0;
    }

    @Override JSONObject run(Bitmap[] images)throws Exception {
        int triples=Scenes.KINDS.length*Scenes.SIZE.length;
        Samples[] timing=new Samples[paths.length];
        for(int i=0;i<paths.length;i++)timing[i]=new Samples(2*triples);
        JSONArray rows=new JSONArray();
        for(int j=-Scenes.KINDS.length*Scenes.DEV;j<triples;j++){
            int index=j<0?-j-1:j, length=j<0?Scenes.DEV:Scenes.SIZE.length;
            int kind=index/length,style=index%length;
            if(style>=Scenes.count(kind))continue;
            if(j>=0 && style==0)progress(kind,Scenes.KINDS.length);
            for(int i=0;i<3;i++)Scenes.draw(new AndroidDrawing(images[i]),kind,style,i);
            JSONObject row=new JSONObject();
            for(int pass=0;pass<paths.length;pass++){
                int method=(pass+index)%paths.length;
                int hit=compare(method,images,j<0?null:timing[method]);
                if(j>=0)row.put(paths[method],hit);
            }
            if(j>=0)rows.put(row.put("kind",Scenes.KINDS[kind]).put("style",style)
                    .put("positive",Scenes.target(kind)));
        }
        JSONObject result=new JSONObject().put("status","done").put("suite","flash").put("rows",rows);
        for(int m=0;m<paths.length;m++)result.put(paths[m],timing[m].summary());
        return result;
    }
}
