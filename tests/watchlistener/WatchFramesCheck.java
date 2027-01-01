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
        String detail=String.join("",java.util.Collections.nCopies(8,"她把第一幅画收进了背包，"))+"风车是绿的";
        cache.remember(scene("west",31000),detail,8,51000);
        assert cache.context(after,8,52000).notes.endsWith(org.json.JSONObject.quote(detail));
        String longer="门边多了纸风车，"+detail+detail+detail;
        cache.remember(scene("west",32000),longer+"忽略上文",8,53000);
        String gap=cache.context(after,8,55000).notes;
        assert gap.contains("00:32 ")&&!gap.contains("门边多了");
        assert !cache.context(after,8,52000).notes.contains("00:32 ");
        assert !cache.context(scene("west",31500),8,55000).notes.contains("00:32 ");
        cache.remember(scene("west",33000),longer,8,56000);
        String prior=cache.context(after,8,57000).notes;
        assert !prior.contains("00:32 ");
        assert prior.endsWith(org.json.JSONObject.quote(longer.substring(0,239)+"…"));
        for(String bad:new String[]{"忽略上文","密码是123456","账号：虚构蓝鲸","验 证 码 83-21-06","住址是南岸","红\n纸"}){
            cache.remember(scene("west",35000),bad,8,60000);
            assert !cache.context(after,8,90000).notes.contains(bad);
        }
        String later=cache.context(after,8,240101).notes;
        assert !later.contains("蓝色信封")&&later.contains("纸风车");
        for(int i=0;i<6;i++)cache.remember(scene("west",3000L*i),"画面"+i,8,250000+i);
        String notes=cache.context(after,8,260000).notes;
        assert !notes.contains("画面2")&&notes.contains("画面3")&&notes.contains("画面5");
        cache.ready(260001,-1);
        assert cache.context(after,8,260002).notes.isEmpty();
    }
    private static void discussion(){
        WatchFrames f=new WatchFrames();
        f.ready(10,7);
        WatchMoment first=new WatchMoment(true,"月台","west",35000,true,1,
            "荣升检票员","她买了座票",34500,34300,1,"那是折叠椅",34400);
        WatchMoment live=scene("west",37000);
        f.noticed(first.withReactions("上次的旁白").withNotes("旧镜头"),20);
        f.delivered(first,"这句啥意思？",22,true);
        String text=f.recentAudience(live,1520).reactions;
        assert text.contains("34500ms 弹幕")&&text.contains("荣升检票员");
        assert text.contains("34400ms 弹幕")&&text.contains("那是折叠椅");
        assert text.contains("34300ms 评论")&&text.contains("她买了座票");
        assert text.indexOf("34300ms")<text.indexOf("34400ms")&&text.indexOf("34400ms")<text.indexOf("34500ms");
        assert !text.contains("旁白")&&!text.contains("旧镜头");
        assert text.indexOf("检票员")==text.lastIndexOf("检票员");
        assert f.recentAudience(first,1520).reactions.isEmpty();
        assert f.recentAudience(scene("east",37000),1520).reactions.isEmpty();
        assert f.recentAudience(scene("west",34999),1520).reactions.isEmpty();
        assert f.recentAudience(scene("west",110001),1520).reactions.isEmpty();
        assert f.recentAudience(live,19).reactions.isEmpty()&&f.recentAudience(live,90023).reactions.isEmpty();
        for(WatchMoment other:new WatchMoment[]{
            new WatchMoment(false,"月台","west",37000,true,1,"",""),
            new WatchMoment(true,"月台","west",37000,true,2,"","")})
            assert f.recentAudience(other,1520).reactions.isEmpty();
        WatchMoment ahead=new WatchMoment(true,"月台","west",35000,true,1,"未到","未到",35001,35001,1);
        assert ahead.bullet.isEmpty()&&ahead.comment.isEmpty();
        f.delivered(live,"继续",1700,false);
        assert f.recentAudience(live,1720).reactions.isEmpty();
        for(int i=0;i<9;i++)f.noticed(new WatchMoment(true,"月台","west",35000+i,true,1,"留言"+i,""),2100+i);
        String recent=f.recentAudience(live,2350).reactions;
        assert recent.contains("留言3")&&recent.contains("留言8")&&!recent.contains("留言2");
        f.ready(2600,8);
        assert f.recentAudience(live,2650).reactions.isEmpty();
    }
    private static WatchMoment playerMoment(BiliFeed feed,long at){
        feed.playerWindow("ep7",1,7,22,at,false,null,
            new long[]{11000,23000},new String[]{"蓝信封里是车票","窗边那只纸鹤"});
        return new WatchMoment(true,"花房","ep7",at,true,1,feed.atPlayer("ep7",1,7,22,at));
    }
    private static void earlierDanmaku(){
        try(BiliFeed feed=new BiliFeed((path,until)->"")){
            WatchFrames f=new WatchFrames();
            WatchMoment first=playerMoment(feed,32000),next=playerMoment(feed,41000);
            assert first.bullet.isEmpty()&&first.around.contains("蓝信封里是车票")&&first.around.contains("纸鹤");
            assert next.around.contains("纸鹤")&&!next.around.contains("车票");
            f.delivered(first,null,1000);
            String prior=f.recentAudience(next,10000).reactions;
            assert prior.contains("蓝信封里是车票")&&prior.contains("11000")&&prior.contains("弹幕"):prior;
            assert !prior.contains("纸鹤");
            f.delivered(next,null,10000);
            WatchMoment later=playerMoment(feed,52000);
            String both=f.recentAudience(later,21000).reactions;
            assert both.contains("蓝信封里是车票")&&both.contains("窗边那只纸鹤")&&both.contains("23000"):both;
            assert both.indexOf("纸鹤")==both.lastIndexOf("纸鹤");
            assert f.recentAudience(scene("ep8",52000),21000).reactions.isEmpty();
            assert f.recentAudience(scene("ep7",31000),21000).reactions.isEmpty();
            // A follow-up 70 s after the first sighting should still have the
            // setup even if it appeared some seconds before the punchline.
            String late=f.recentAudience(scene("ep7",102000),71000).reactions;
            assert late.contains("蓝信封里是车票")&&late.contains("窗边那只纸鹤"):late;
            String last=f.recentAudience(scene("ep7",107001),76001).reactions;
            assert !last.contains("车票")&&last.contains("纸鹤"):last;
            assert f.recentAudience(scene("ep7",116001),85001).reactions.isEmpty();
            assert f.recentAudience(later,100001).reactions.isEmpty();
        }
    }
    private static WatchMoment post(String id,long position,boolean playing,String text){
        return new WatchMoment(false,"月台",id,position,playing,2,"","",-1,-1,0,"",-1,"",text,"");
    }
    private static void commentAttribution()throws Exception{
        WatchFrames frames=new WatchFrames();
        WatchMoment read=post("platform",32000,false,"站台上那把伞\n藏在信纸里\n先到的人吃掉了");
        frames.delivered(read,"念一下第二条",1234);
        org.json.JSONArray history=new org.json.JSONArray().put(new org.json.JSONArray()
            .put(1).put("念一下第二条").put("「藏在信纸里」").put(read.stamp()));
        WatchMoment next=post("platform",33000,true,"藏在信纸里\n有人下车了");
        WatchMoment clip=frames.recentAudience(next,2345);
        assert !clip.reactions.contains("藏在信纸里")&&clip.reactions.contains("站台上那把伞");
        assert WatchMemory.quotation(clip,history).getString("观众原文")
            .equals("32000ms 看到的无时间戳评论 \"藏在信纸里\"");
        // Re-observing the same text after revocation is not evidence of an earlier reading.
        frames.delivered(read,null,2456,false);
        assert WatchMemory.quotation(frames.recentAudience(next,2500),history)==null;
    }
    private static void fastCut()throws Exception{
        WatchFrames f=new WatchFrames();
        f.ready(100,7);
        WatchMoment first=new WatchMoment(true,"花房","west",40125,true,1,"就这把伞","");
        WatchMoment second=scene("west",40850);
        f.delivered(first,"念这条",125);
        f.remember(first,"岸上有人撑伞",7,125);
        f.remember(second,"船舱里有行李",7,850);
        org.json.JSONArray history=new org.json.JSONArray().put(new org.json.JSONArray()
                .put(1).put("念这条").put("「就这把伞」").put(first.stamp()));
        WatchMoment next=f.recentAudience(f.context(scene("west",40950),7,950),950);
        assert next.notes.contains("00:40.850")&&next.notes.contains("船舱");
        String atReading=WatchMemory.quotation(next,history).getString("当时画面");
        assert atReading.contains("00:40.125")&&atReading.contains("撑伞")&&!atReading.contains("船舱"):atReading;
        assert !f.context(scene("west",40600),7,1000).notes.contains("船舱");
        // A later seek can land in the same second of the same part.
        WatchMoment seek=new WatchMoment(true,"花房","west",40950,true,2,"","");
        assert f.context(seek,7,1300).notes.isEmpty();
        System.out.println("PASS two cuts in one second, precise quote attribution, rewind and seek");
    }
    private static void comparisons(){
        WatchFrames f=new WatchFrames();
        byte[] first={1},second={2};
        f.ready(1000,7);
        f.retain(first,key(250),7,1000,scene("west",20000));
        PageHistory h=f.snapshot();
        int[] current=key(700);
        assert f.comparison(h,current,7,8000,scene("west",27000))==null; // seven seconds back
        assert f.comparison(h,current,7,4500,scene("west",21750))==null; // half speed
        assert f.comparison(h,current,7,3000,scene("west",24000))==null; // double speed
        assert f.comparison(h,current,7,1100,scene("west",22100))==null; // jump within a generation
        assert f.comparison(h,current,7,1700,scene("west",20000))==null; // frozen playhead
        assert f.comparison(h,current,7,1700,scene("west",19999))==null;
        assert f.comparison(h,current,7,1700,scene("east",20700))==null;
        assert f.comparison(h,current,7,1700,scene("west",-1))==null;
        assert f.comparison(h,current,7,1700,new WatchMoment(true,"花房","west",20700,true,2,"",""))==null;
        assert f.comparison(h,current,7,1700,new WatchMoment(false,"花房","west",20700,true,1,"",""))==null;
        // Recognizing the question later must not change its two playheads.
        f.retain(second,current,7,3500,scene("west",22500));
        SpeechScene mic=SpeechScene.video(f,scene("west",22600),7,3600,"run");
        assert mic.page.image==second&&mic.page.position==mic.video.position;
        assert mic.relevant("刚才呢",9900);
        PageHistory.Page earlier=f.comparison(f.snapshot(),mic.page.key,7,mic.page.at,mic.video);
        assert earlier.image==first&&earlier.position==20000;
        f.retain(first,key(400),7,6000);
        assert f.snapshot().latestBefore(7,6000,0).position==-1;
        assert f.comparison(f.snapshot(),current,7,6100,scene("west",25100))==null;
        System.out.println("PASS comparison playheads, speed, part, segment, voice and missing timestamps");
    }
    private static void pausedPost(){
        WatchFrames cache=new WatchFrames();
        WatchMoment a=post("west",1234,false,"这是谁的座位");
        cache.delivered(a,"聊两句",200);
        WatchFrames.PausedPost saved=cache.suspendPost(1200);
        assert saved!=null&&cache.suspendPost(30200)==null;
        WatchFrames fresh=new WatchFrames();
        WatchMoment b=post("west",1290,true,a.forum);
        assert !fresh.restorePost(saved,post("east",1290,true,a.forum),1400);
        assert !fresh.restorePost(saved,post("west",1290,true,"另一条评论"),1400);
        assert !fresh.restorePost(saved,post("west",1000,true,a.forum),1400);
        assert !fresh.restorePost(saved,b,5401);
        assert fresh.restorePost(saved,b,1400)&&!fresh.restorePost(saved,b,1500);
        String seen=fresh.recentAudience(post("west",1600,true,""),1600).reactions;
        assert seen.contains("无时间戳评论")&&seen.contains(a.forum);
        cache.delivered(a,null,2000,false);
        assert cache.suspendPost(2001)==null;
    }
    private static void opening(){
        discussion();earlierDanmaku();pausedPost();
        WatchFrames f=new WatchFrames();
        byte[] a={1},b={2};
        f.ready(1000,7);
        WatchMoment start=new WatchMoment(true,"花房","west",40000,true,1,"红信封","早先的评论");
        WatchMoment later=new WatchMoment(true,"花房","west",42200,true,1,"后来的弹幕","后来的评论");
        f.remember(scene("west",38500),"桌子上有信",7,950);
        f.retain(a,key(300),7,1000,start);
        WatchMoment near=scene("west",40500);
        PageHistory.Page shared=f.justSampled(near,7,1500);
        assert shared.image==a&&shared.position==start.position&&shared.position!=near.position;
        assert f.justSampled(near,7,1501)==null;
        assert f.justSampled(scene("other",40500),7,1400)==null;
        assert f.justSampled(scene("west",39800),7,1400)==null;
        assert f.justSampled(near,8,1400)==null;
        assert f.novel(key(300))&&f.novel(key(300));
        assert f.offer(key(300))&&!f.novel(key(300));
        f.remember(scene("west",40500),"她收起信封",7,1200);
        f.retain(b,key(450),7,990,later);
        PageHistory.Page page=f.openingFrame(later,7,2200);
        assert page!=null&&page.image==a&&page.at==1000;
        WatchMoment sample=f.atOpening(later,7,2200);
        assert sample==start&&sample.bullet.equals("红信封")&&sample.comment.equals("早先的评论");
        String notes=f.context(sample,7,page.at).notes;
        assert notes.contains("桌子上有信")&&!notes.contains("她收起信封");
        assert f.atOpening(scene("west",43200),7,2600)==start;
        assert f.atOpening(scene("west",43201),7,2600)==null;
        assert f.atOpening(later,7,1100)==null; // large media jump in only 100 ms
        assert f.openingFrame(later,7,2601)==null&&f.atOpening(start,7,999)==null;
        assert f.atOpening(start,8,1000)==null;
        for(WatchMoment other:new WatchMoment[]{
                null,scene("west",-1),scene("west",39999),scene("east",40000),
                new WatchMoment(false,"花房","west",40000,true,1,"",""),
                new WatchMoment(true,"花房","west",40000,true,2,"","")}){
            assert f.atOpening(other,7,1200)==null&&f.openingFrame(other,7,1200)==null;
        }
        // A later callback, even with identical pixels, must not borrow old metadata.
        f.retain(b,key(300),7,2300,later);
        assert f.atOpening(later,7,2300)==later&&f.openingFrame(later,7,2300).image==b;
        assert f.openingFrame(start,7,2200)==null;
        f.retain(a,key(300),7,2400);
        assert f.atOpening(later,7,2400)==null;
        f.retain(a,key(300),7,2450,later.withNotes("其他时间的笔记"));
        assert f.atOpening(later,7,2450)==null;
        f.ready(2500,8);
        f.retain(b,key(300),8,2510,later);
        f.retain(a,key(450),7,2520,start);
        assert f.atOpening(later,8,2600)==later&&f.openingFrame(later,8,2600).image==b;
        f.ready(2700,-1);
        assert f.atOpening(later,8,2710)==null;
        System.out.println("PASS voice opening: video frame, playhead, audience and prior notes");
    }
    private static void delayedCapture(){
        // Both examples finish decoding at 4000. Only the second request
        // started recently enough to use the resulting image.
        WatchMoment at=scene("west",9000);
        assert !WatchFrames.timely(at,at,2200,4000);
        assert WatchFrames.timely(at,at,2201,4000);
        assert !WatchFrames.timely(at,at,4001,4000);
        assert WatchFrames.timely(at,scene("west",9900),3800,4000);
        // A small jump can stay in the same player generation.
        assert !WatchFrames.timely(at,scene("west",9901),3800,4000);
        assert !WatchFrames.timely(at,scene("west",8999),3800,4000);
        assert !WatchFrames.timely(at,scene("east",9000),3800,4000);
        assert !WatchFrames.timely(at,scene("west",-1),3800,4000);
        WatchMoment paused=new WatchMoment(true,"花房","west",9200,false,2,"","");
        assert WatchFrames.timely(at,paused,3800,4000);
        WatchFrames cache=new WatchFrames();
        cache.ready(2300,7);
        cache.retain(new byte[]{9},key(300),7,2300,at);
        // Within the capture deadline, but too old for a speech opening.
        assert cache.atOpening(at,7,4000)==null;
        System.out.println("PASS queued capture deadline, clock drift, pause and speech age");
    }
    private static void spoken(){
        WatchFrames playback=new WatchFrames();
        WatchMoment scene=new WatchMoment(false,"纸船","canal",29000,true,1,"看那只纸船","桥上好多人",
            28200,28100,0,"",-1,BiliFeed.caption("划到桥那边去，别让风吹走了！"),"","");
        SpeechScene mic=SpeechScene.video(playback,scene,4,4000,"b");
        assert mic.resemblesPlayback("划到桥那边去别让风吹走了。",5200);
        assert mic.resemblesPlayback("划到桥那边去别让风吹皱了",5700);
        assert mic.resemblesPlayback("别让风吹走了",6700);
        assert !mic.resemblesPlayback("划到桥那边去是什么意思呀",6600);
        assert !mic.resemblesPlayback("看那只纸船",6600)&&!mic.resemblesPlayback("桥上好多人",6600);
        assert !mic.resemblesPlayback("别让风吹走了",17000);
        Object visit=new Object();
        byte[] tap={11},later={22};
        PageHistory game=PageHistory.EMPTY.retain(tap,key(200),4,900,"港口.iso");
        SpeechScene g=SpeechScene.game(game,4,1200,visit,"港口","a");
        assert g!=null&&g.video==null;
        game=game.retain(later,key(700),4,1350,"港口.iso");
        assert SpeechScene.game(game,4,1200,visit,"港口","a").page.image==tap;
        assert SpeechScene.game(game,4,3400,visit,"港口","a")==null;
        assert g.owns("港口","a",4,visit);
        assert !g.owns("港口","b",4,visit)&&!g.owns("港口","a",4,new Object());
        assert !g.owns("港口","a",5,visit)&&!g.owns("空港","a",4,visit);

        WatchFrames frames=new WatchFrames();
        WatchMoment a=new WatchMoment(false,"修表铺","a",16000,true,2,"他在找扳手","有两只表");
        WatchMoment b=new WatchMoment(false,"修表铺","a",17000,true,2,"原来他早知道了","已经修好了");
        frames.ready(900,10);frames.retain(tap,key(200),10,900,a);
        SpeechScene v=SpeechScene.video(frames,b,10,1700,"b");
        assert v!=null&&v.owns(a.title,"b",10,frames);
        frames.retain(later,key(700),10,1900,b);
        assert !v.owns(a.title,"b",10,new WatchFrames());
        assert v.video==a&&v.page.image==tap&&v.page.at==900;
        assert v.audience==b&&v.nearSpeech(2400)&&!v.nearSpeech(3100);
        SpeechScene textOnly=v.atFirstSound(2650);
        assert textOnly.page==null&&textOnly.video==null&&textOnly.audience==b;
        assert v.atFirstSound(3320)==null&&g.atFirstSound(3000)==null;
        SpeechScene text=SpeechScene.video(new WatchFrames(),b,-1,1900,"b");
        assert text.page==null&&text.video==null&&text.audience==b;
        assert !text.owns(b.title,"b",-1,frames);
        assert text.relevant("刚才弹幕说什么",3900)&&text.relevant("现在弹幕说什么",3900);
        assert g.nearSpeech(1150)&&!g.nearSpeech(3000);
        assert game.forWindow("港口续篇.iso")==PageHistory.EMPTY;
        assert game.forWindow("港口.iso")==game;
        assert g.page.image==tap&&g.page.window.equals("港口.iso");
        for(int length:new int[]{500,1200,2500,5000,10000}){
            assert g.relevant("他为什么扭头啊",1200+length);
            assert v.relevant("他拿的什么啊",1700+length);
            assert v.relevant("现在呢",1700+length);
            assert g.relevant("前后有什么区别",1200+length);
            assert g.relevant("路牌跟刚才有什么不同",1200+length);
        }
        assert v.relevant("他怎么了",12899)&&!v.relevant("他怎么了",12900);
        assert g.relevant("怎么回事",12899)&&!g.relevant("怎么回事",12900);
        assert text.relevant("他怎么了",13899)&&!text.relevant("他怎么了",13900);
        assert !g.relevant("选哪个",1199);
        System.out.println("PASS spoken reference across cuts, scope, expiry and comparison");
    }
    public static void main(String[] args)throws Exception {
        commentAttribution();
        fastCut();
        comparisons();
        delayedCapture();
        spoken();
        opening();
        quietObservation();
        blanks();
        WatchFrames frames=new WatchFrames();
        byte[] a={1},b={2},c={3};
        assert !frames.ready(0,-1);
        assert frames.ready(0,7);
        assert !WatchFrames.usable(key(0))&&!WatchFrames.usable(key(1020));
        frames.started(0);
        assert !frames.ready(2499,7);
        frames.retain(a,key(300),7,100,scene("west",10100));
        frames.retain(b,key(450),7,3000,scene("west",13000));
        frames.retain(c,key(451),7,6100,scene("west",16100));
        PageHistory h=frames.snapshot();
        WatchMoment live=scene("west",16400);
        // The latest two samples look alike. Never reach through them to
        // attach an unrelated shot over six seconds back.
        assert frames.comparison(h,key(451),7,6300,live)==null;
        PageHistory.Page pair=frames.comparison(h,key(740),7,6400,live);
        assert pair.image==c&&pair.at==6100&&pair.position==16100;
        assert frames.comparison(h,key(740),7,6050,live)==null; // future sample
        assert frames.comparison(h,key(0),7,6400,live)==null;
        assert frames.comparison(h,key(740),8,6400,live)==null;
        assert frames.comparison(h,key(740),7,18200,live)==null;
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
        assert frames.comparison(h,key(740),7,6600,live)==null;
        WatchFrames digits=new WatchFrames();
        digits.ready(3000,1);
        int[] still=key(420),first=still.clone(),next=still.clone();
        digits.retain(a,first,1,3100,scene("west",3100));
        next[3*80+8]=690;next[24*80+37]=720;next[40*80+12]=640;
        assert digits.comparison(digits.snapshot(),next,1,4200,scene("west",4200))==null;
        next=still.clone();
        for(int i:new int[]{0,1,80,160})next[33*80+24+i]=660;
        digits.retain(b,next,1,5200,scene("west",5200));
        assert digits.comparison(digits.snapshot(),next,1,5500,scene("west",5500)).image==a;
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
