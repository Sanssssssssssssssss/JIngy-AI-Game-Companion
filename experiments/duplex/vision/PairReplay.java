package cn.xiaojing.duo;

import java.util.Arrays;

/** Probe the same video cache at many question times without triggering more captures. */
public final class PairReplay {
    private static final int WINDOW=42;
    private static WatchMoment clip(long position){
        return new WatchMoment(false,"港口","p1",position,true,1,"","");
    }
    private static int[] pixels(long position){
        int[] key=new int[80*48];
        int level=(int)(position/6700%3)*260+140;
        Arrays.fill(key,level);
        for(int row=10;row<=34;row++)Arrays.fill(key,row*80+32,row*80+48,level+130);
        return key;
    }
    private static void run(double speed){
        WatchFrames cache=new WatchFrames();
        int reads=0,reused=0,old=0,far=0,paired=0;
        for(int t=0;t<180000;t+=50){
            long position=1000+(long)(speed*t);
            if(t%850==0&&cache.ready(t,WINDOW)){
                cache.started(t);
                cache.retain(new byte[]{1},pixels(position),WINDOW,t,clip(position));
                reads++;
            }
            if(t%100!=0)continue;
            PageHistory.Page shared=cache.justSampled(clip(position),WINDOW,t);
            long sampled=t;
            if(shared!=null){
                sampled=shared.at;
                position=shared.position;
                reused++;
            }
            int[] key=pixels(position);
            PageHistory history=cache.snapshot();
            // All changes here are full-screen cuts. The old detail check
            // therefore selects exactly the same samples as PageHistory.
            PageHistory.Page before=history.previous(key,WINDOW,sampled);
            if(before!=null&&before.at<sampled&&sampled-before.at<12000){
                old++;
                if(Math.max(sampled-before.at,position-before.position)>=6500)far++;
            }
            PageHistory.Page after=cache.comparison(history,key,WINDOW,sampled,clip(position));
            if(after!=null){
                if(after!=before||after.position>=position||after.at>=sampled)
                    throw new AssertionError("unrelated or future comparison");
                paired++;
            }
        }
        System.out.printf("%.1fx reads=%d reused=%d old=%d far=%d new=%d%n",speed,reads,reused,old,far,paired);
    }
    public static void main(String[] args){
        for(double speed:new double[]{.5,1,1.5,2})run(speed);
    }
}
