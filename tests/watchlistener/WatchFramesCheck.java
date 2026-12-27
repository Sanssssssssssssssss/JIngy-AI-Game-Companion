package cn.xiaojing.duo;

import java.util.Arrays;

public final class WatchFramesCheck {
    private static int[] key(int value){
        int[] a=new int[80*48];Arrays.fill(a,value);
        return a;
    }
    public static void main(String[] args) {
        WatchFrames frames=new WatchFrames();
        byte[] a={1},b={2},c={3};
        assert !frames.ready(0,-1);
        assert frames.ready(0,7);
        assert !WatchFrames.usable(key(0))&&!WatchFrames.usable(key(1020));
        frames.started(0);
        assert !frames.ready(2499,7);
        frames.retain(a,key(300),7,100);
        frames.retain(b,key(450),7,3000);
        frames.retain(c,key(451),7,6100);
        PageHistory h=frames.snapshot();
        assert WatchFrames.previous(h,"刚才那人去哪了",key(451),7,6300)==a;
        assert WatchFrames.previous(h,"她为什么走了",key(740),7,6400)==c;
        assert WatchFrames.previous(h,"哪些字是红色",key(740),7,6400)==null;
        assert WatchFrames.previous(h,"前一句说什么",key(0),7,6400)==null;
        assert WatchFrames.previous(h,"她原来在这吗",key(740),8,6400)==null;
        assert WatchFrames.previous(h,"之前呢",key(740),7,18200)==null;
        WatchFrames sequence=new WatchFrames();
        sequence.ready(0,7);
        sequence.retain(a,key(300),7,500);
        sequence.retain(b,key(450),7,9000);
        sequence.ready(12500,7);
        assert sequence.snapshot().mark(a)==null&&sequence.snapshot().mark(b)!=null;
        sequence.ready(21000,7);
        assert sequence.snapshot()==PageHistory.EMPTY;
        assert frames.offer(key(300))&&!frames.offer(key(310));
        assert frames.ready(6500,8)&&frames.offer(key(300));
        assert WatchFrames.previous(frames.snapshot(),"刚才呢",key(740),7,6600)==null;
        WatchFrames fresh=new WatchFrames();
        int idle=0;
        for(long t=0;t<60000;t+=850){
            if(!fresh.ready(t,4))continue;
            fresh.started(t);fresh.retain(a,key(410),4,t+120);idle++;
        }
        assert idle<=14:idle;
        System.out.println("PASS previous frames, revoked sharing, expiry, blank surfaces, static samples/min="+idle);
    }
}
