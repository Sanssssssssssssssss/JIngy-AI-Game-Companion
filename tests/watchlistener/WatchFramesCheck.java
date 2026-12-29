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
    private static void quoteThread(){
        WatchFrames f=new WatchFrames();
        f.ready(100,1);
        WatchMoment lead=new WatchMoment(false,"巷口","lane",82000,true,1,
            "店长工资算小鱼干","",81500,-1,1,"每天一条小鱼干",80100,"","","[\"招一只店长\"]");
        f.noticed(lead,100);
        // Six seconds passed after the quoted line, then a cut before the follow-up.
        WatchMoment line=new WatchMoment(false,"巷口","lane",102000,true,1,
            "我的也给它吧","另一条评论",96000,99900,0);
        f.remember(lead,"猫爪在柜台上按了个印",1,100);
        // Two cuts before the question. Only the observation from before
        // the utterance, not even the one before it was read aloud, fits.
        f.remember(new WatchMoment(false,"巷口","lane",98000,true,1,"",""),"巷尾的钟响了",1,18000);
        f.delivered(line,"弹幕说什么？",20000);
        WatchMoment live=new WatchMoment(false,"巷口","lane",119000,true,1,
            "今天吃面","新来的",119000,119000,0,"",-1,
            "\n分区=\"动物\"\n屏上字幕=\"去隔壁点碗面\"\n投稿标签（只作题材线索）=[\"流浪猫\"]","","");
        String q="啥意思？";
        String preview=f.recall(live,q,37000).evidence(q,false);
        assert preview.contains("猫爪")&&!preview.contains("钟响"):preview;
        assert f.recall(live,"别看画面，只看弹幕，这句啥意思？",37000).notes.isEmpty();
        assert preview.contains("给它吧")&&preview.contains("小鱼干")&&preview.contains("流浪猫"):preview;
        assert !preview.contains("去隔壁")&&!preview.contains("另一条评论")&&!preview.contains("今天吃面"):preview;
        String meta="这个投稿打了哪些标签？";
        assert WatchQuestion.of(meta,false)==WatchQuestion.METADATA;
        assert WatchQuestion.listTags(meta)&&WatchQuestion.listTags("这个视频有什么标签？");
        assert !WatchQuestion.listTags("投稿标签里哪个是反话？")&&!WatchQuestion.listTags("有什么标签和简介？");
        assert live.tagLine().contains("流浪猫")&&!live.tagLine().contains("动物");
        assert line.tagLine().contains("没拿到");
        assert WatchQuestion.liveAction("这个在干嘛？")&&WatchQuestion.liveAction("现在画面里她在做什么");
        assert !WatchQuestion.liveAction("你在干嘛？")&&!WatchQuestion.liveAction("他到底为什么这么做？");
        assert live.evidence(meta,false).contains("流浪猫")&&!live.evidence(meta,false).contains("隔壁");
        assert f.recall(live,"别看弹幕，什么情况",38000)==live;
        f.ready(40000,2);
        assert f.recall(live,q,40100)==live;
    }
    private static void discussion(){
        quoteThread();
        WatchFrames f=new WatchFrames();
        f.ready(10,-1); // Public comments with no screen-share permission.
        WatchMoment m=new WatchMoment(true,"月台","west",25000,true,1,"行李买座了","箱子才是头等舱");
        f.noticed(m.withNotes("这条画面记录不可借给观众"),20);
        WatchMoment next=new WatchMoment(true,"月台","west",38500,true,1,"路灯亮了","");
        String challenge="可弹幕不是说买座了吗？";
        WatchFrames question=new WatchFrames();
        question.noticed(m,20);
        question.delivered(m,"这是谁的座位？",111);
        question.noticed(next,12500);
        String evidence=question.recall(next,challenge,13520).evidence(challenge,false);
        assert evidence.contains("行李买座")&&!evidence.contains("路灯")&&!evidence.contains("头等舱");
        String current="现在弹幕怎么又说买座？";
        assert question.recall(next,current,13520).reactions.isEmpty();
        assert question.recall(next,challenge,92000).reactions.isEmpty();
        assert question.recall(next,"可是评论区明明说买座了？",13520).reactions.isEmpty();
        WatchMoment latest=new WatchMoment(true,"月台","west",39100,true,1,"谁给行李买座","灯灭了");
        assert question.recall(latest,challenge,13520)==latest;
        assert question.recall(new WatchMoment(true,"月台","east",39100,true,1,"前排",""),challenge,13520).reactions.isEmpty();
        String ask="他们说的那个买座的是谁？";
        WatchMoment recalled=f.recall(next,ask,13520);
        assert recalled.reactions.contains("行李买座")&&!recalled.reactions.contains("记录");
        assert recalled.evidence(ask,false).contains("行李买座");
        String text=f.recall(next,"刚才评论说了啥",13520).reactions;
        assert text.contains("头等舱")&&!text.contains("行李买座");
        assert f.recall(next,"别看弹幕，那个座位是谁的？",13520)==next;
        assert f.recall(next,"我今天真的很难受",13520)==next;
        WatchMoment line=new WatchMoment(true,"月台","west",26000,true,1,"荣升检票员","这句不是刚念的原文",26000,26000,0,"猫在闸口给人按爪印",25000);
        String query="弹幕说什么？";
        assert line.quote(query).equals("荣升检票员");
        assert !line.evidence(query,false).contains("按爪印");
        f.delivered(line,query,1000);
        f.noticed(next,13520); // another quiet scan cannot change the subject.
        WatchMoment cut=new WatchMoment(true,"月台","west",67000,true,1,"列车进站了","新车来了");
        for(String probe:new String[]{"啥意思？","那是啥梗","这句什么意思","你说的是什么意思啊？","为啥","这门神是夸人？","那他在阴阳谁呀"}){
            assert WatchQuestion.of(probe,false)==WatchQuestion.FOLLOW_UP:probe;
            String packet=f.recall(cut,probe,42000).evidence(probe,false);
            assert packet.contains("荣升检票员")&&packet.contains("按爪印")&&!packet.contains("这句不是")&&!packet.contains("列车进站")&&!packet.contains("路灯"):packet;
            f.delivered(cut,probe,42000);
        }
        String match="那句跟画面有关吗？";
        String check=f.recall(cut,match,42000).evidence(match,false);
        assert check.contains("荣升检票员")&&!check.contains("这句不是")&&!check.contains("列车进站"):check;
        assert f.recall(cut,"现在弹幕说什么",42000)==cut;
        assert WatchQuestion.of("现在屏幕这句什么意思？",false).image;
        assert WatchQuestion.of("这句字幕是在骂人吗？",false).image;
        assert WatchQuestion.of("我想发条弹幕，帮我配一句",false)==WatchQuestion.SCENE;
        assert WatchQuestion.of("有人发了条弹幕，啥意思",false).crowd;
        assert f.recall(cut,"啥意思",92000)==cut;
        f.delivered(cut,"你昨天在干嘛",43000);
        assert f.recall(cut,"为啥",44000)==cut;
        String again="你刚刚念的弹幕再说一遍，这个不用解释。";
        assert f.recall(cut,again,54000).quote(again).equals("荣升检票员");
        assert f.recall(cut,again,92000).quote(again).isEmpty();
        assert f.recall(cut,"你刚才念的评论再说一遍",54000)==cut;

        assert f.recall(next,"刚才还在笑，看这句字幕突然想我家小狗了。",13520)==next;
        assert f.recall(next,"所以你现在有空吗？",13520)==next;
        assert f.recall(next,"现在弹幕说了啥？",13520)==next;
        assert f.recall(next,ask,19)==next&&f.recall(next,ask,90021)==next;
        assert f.recall(scene("east",35000),ask,15000).reactions.isEmpty();
        WatchMoment before=new WatchMoment(true,"月台","west",24999,true,1,"","");
        assert f.recall(before,ask,15000)==before;
        f.ready(15001,7);
        assert f.recall(next,ask,15001)==next;
    }
    private static void opening(){
        discussion();
        WatchFrames f=new WatchFrames();
        byte[] a={1},b={2};
        f.ready(1000,7);
        WatchMoment start=new WatchMoment(true,"花房","west",40000,true,1,"红信封","早先的评论");
        WatchMoment later=new WatchMoment(true,"花房","west",42200,true,1,"后来的弹幕","后来的评论");
        f.remember(scene("west",38500),"桌子上有信",7,950);
        f.retain(a,key(300),7,1000,start);
        WatchMoment near=scene("west",40500);
        assert f.justSampled(near,7,1500).image==a;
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
        assert text.relevant("刚才弹幕说什么",3900)&&!text.relevant("现在弹幕说什么",3900);
        assert g.nearSpeech(1150)&&!g.nearSpeech(3000);
        assert game.forWindow("港口续篇.iso")==PageHistory.EMPTY;
        assert game.forWindow("港口.iso")==game;
        assert g.page.image==tap&&g.page.window.equals("港口.iso");
        for(int length:new int[]{500,1200,2500,5000,10000}){
            assert g.relevant("他为什么扭头啊",1200+length);
            assert v.relevant("他拿的什么啊",1700+length);
            assert !v.relevant("现在呢",1700+length);
            assert !g.relevant("前后有什么区别",1200+length);
            assert !g.relevant("路牌跟刚才有什么不同",1200+length);
        }
        assert v.relevant("他怎么了",12899)&&!v.relevant("他怎么了",12900);
        assert g.relevant("怎么回事",12899)&&!g.relevant("怎么回事",12900);
        assert text.relevant("他怎么了",13899)&&!text.relevant("他怎么了",13900);
        assert !g.relevant("选哪个",1199);
        System.out.println("PASS spoken reference across cuts, scope, expiry and comparison");
    }
    public static void main(String[] args) {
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
        frames.retain(a,key(300),7,100);
        frames.retain(b,key(450),7,3000);
        frames.retain(c,key(451),7,6100);
        PageHistory h=frames.snapshot();
        assert WatchFrames.previous(h,"刚才那人去哪了",key(451),7,6300)==a;
        assert WatchFrames.previous(h,"她为什么走了",key(740),7,6400)==c;
        assert WatchFrames.previous(h,"",key(740),7,6400)==c;
        assert WatchFrames.previous(h,"他在干嘛",key(451),7,6300)==null; // older than 6s
        assert WatchFrames.previous(h,"她在干嘛",key(740),7,6050)==null; // future sample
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
