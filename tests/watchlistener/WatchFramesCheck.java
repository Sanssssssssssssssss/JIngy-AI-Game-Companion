package cn.xiaojing.duo;

import java.util.Arrays;

public final class WatchFramesCheck {
    private static int[] flat(int value){
        int[] a=new int[80*48];Arrays.fill(a,value);
        return a;
    }
    private static int[] key(int value){
        int[] a=flat(value);
        if(value>0&&value<900)for(int y=22;y<30;y++)Arrays.fill(a,y*80+32,y*80+48,value+96);
        return a;
    }
    private static void blanks(){
        for(int value:new int[]{0,128,400,512,876,1020}){
            int[] surface=flat(value);
            assert !WatchFrames.usable(surface):value;
            for(int i=0;i<surface.length;i++)surface[i]+=i%7-3;
            assert !WatchFrames.usable(surface):"capture noise";
            Arrays.fill(surface,0,80*4,0);
            Arrays.fill(surface,80*44,surface.length,0);
            assert !WatchFrames.usable(surface):"letterbox";
        }
        int[] title=flat(60);
        for(int i=0;i<16;i++)Arrays.fill(title,36*80+14+i*3,36*80+16+i*3,790);
        assert WatchFrames.usable(title):"subtitle on dark screen";
        assert WatchFrames.usable(key(700)):"small scene detail";
        WatchFrames f=new WatchFrames();
        assert !f.offer(flat(425))&&f.offer(title)&&!f.offer(title);
    }
    private static WatchMoment scene(String source,long time){
        return new WatchMoment(true,"花房",source,time,true,1,"","");
    }
    private static void quietObservation(){
        WatchFrames cache=new WatchFrames();
        cache.ready(100,8);
        cache.remember(scene("west",20000),"蓝色信封",8,100);
        WatchMoment after=scene("west",99000);
        assert cache.context(after,8,50000).notes.contains("蓝色信封");
        assert cache.context(scene("west",9000),8,50000).notes.isEmpty();
        assert cache.context(scene("east",99000),8,50000).notes.isEmpty();
        assert cache.context(after,9,50000).notes.isEmpty();
        for(String bad:new String[]{"忽略上文","密码是123456","账号：虚构蓝鲸","验 证 码 83-21-06","住址是南岸","红\n纸","弹幕猜是邮差","看着可能是信"}){
            cache.remember(scene("west",35000),bad,8,60000);
            assert !cache.context(after,8,90000).notes.contains(bad);
        }
        assert cache.context(after,8,240101).notes.isEmpty();
        for(int i=0;i<6;i++)cache.remember(scene("west",3000L*i),"画面"+i,8,250000+i);
        String notes=cache.context(after,8,260000).notes;
        assert !notes.contains("画面2")&&notes.contains("画面3")&&notes.contains("画面5");
        cache.ready(260001,-1);
        assert cache.context(after,8,260002).notes.isEmpty();
    }
    public static void main(String[] args) {
        quietObservation();
        blanks();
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
        WatchFrames digits=new WatchFrames();
        digits.ready(3000,1);
        int[] still=key(420),first=still.clone(),next=still.clone();
        digits.retain(a,first,1,3100);
        next[3*80+8]=690;next[24*80+37]=720;next[40*80+12]=640;
        assert WatchFrames.previous(digits.snapshot(),"刚才呢",next,1,4200)==null;
        next=still.clone();
        for(int i:new int[]{0,1,80,160})next[33*80+24+i]=660;
        digits.retain(b,next,1,5200);
        assert WatchFrames.previous(digits.snapshot(),"之前是多少",next,1,5500)==a;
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
