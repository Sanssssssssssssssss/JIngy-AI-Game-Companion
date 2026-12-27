package cn.xiaojing.duo;

import android.os.SystemClock;
import org.json.JSONObject;
import java.io.File;
import java.util.List;

/** Real journal, memory selectors and controller. This test never requests a public feed. */
public final class WatchPartyCheck {
    private static void timing(){
        for(float speed:new float[]{0.5f,1f,2f}){
            WatchClock clock=new WatchClock();
            long now=2000, position=7000;
            clock.update("first",now,position,true,speed);
            assert clock.due(now,position,position,true).isEmpty();
            int ticket=clock.generation;
            for(int i=0;i<5;i++){
                now+=1000;
                position+=Math.round(1000*speed);
                assert !clock.update("first",now,position,true,speed);
            }
            assert clock.fresh(ticket,now-3000,now);
            assert !clock.fresh(ticket,now-6000,now);
            assert clock.due(now,position+1,position+2,false).isEmpty();
            assert clock.due(now,position-6000,-1,false).isEmpty();
            assert clock.due(now,-1,position-11000,false).isEmpty();
            assert !clock.due(now,-1,position-8000,false).isEmpty();
            String slot=clock.due(now,position-500,-1,false);
            assert !slot.isEmpty();
            clock.take(now,slot);
            assert clock.due(now,position,-1,false).isEmpty();
            clock.update("first",now,position,false,speed);
            assert !clock.fresh(ticket,now,now);
            assert clock.due(now,position,position,true).isEmpty();
            now+=45000;
            clock.update("first",now,position,true,speed);
            ticket=clock.generation;
            clock.update("first",now+3000,position+Math.round(3000*speed),true,speed);
            assert clock.due(now+3000,-1,position-500,false).isEmpty();
            for(long target:new long[]{90000,1000,-1,8500}){
                now+=4000;
                assert clock.update("first",now,target,true,speed);
                assert !clock.fresh(ticket,now-1000,now);
                ticket=clock.generation;
                assert clock.due(now,target,target,true).isEmpty();
            }
            assert !clock.fresh(ticket,now,now+3300);
            assert clock.update("next",now,8500,true,speed);
            assert !clock.fresh(ticket,now,now);
        }
    }
    private static void silence(){
        WatchClock c=new WatchClock();
        c.update("episode",0,0,true,1);
        for(int i=1;i<=24;i++){
            long ms=i*1000L;
            c.update("episode",ms,ms,true,1);
            if(i<15)assert c.due(ms,-1,-1,true).isEmpty();
        }
        assert !c.due(24000,-1,-1,true).isEmpty();
        assert c.due(24000,-1,-1,false).isEmpty();
        c.player(24000);
        for(long ms=25000;ms<48000;ms+=1000){
            c.update("episode",ms,ms,true,1);
            assert c.due(ms,ms,ms,true).isEmpty();
        }
        c.update("episode",48000,48000,true,1);
        assert !c.due(48000,47900,47900,true).isEmpty();
        int ticket=c.generation;
        assert c.update("episode",48850,47000,true,1);
        assert !c.fresh(ticket,48000,48850);
    }
    private static void manual() throws Exception {
        MainActivity activity=new MainActivity();
        try(WatchParty p=new WatchParty(activity)){
            int before=WatchListener.reads;
            assert p.start("series","ep457",15000,false);
            assert p.on()&&p.current.title.equals(WatchMoment.SERIES);
            WatchMoment first=p.current;
            assert new JSONObject(p.status()).getBoolean("manual");
            assert !p.start("bad","av2",0,false);
            assert !p.start("auto","",1000,false);
            assert !p.start("video","https://example.org/video/av6",0,false);
            assert p.current==first;
            p.notifyPage();p.notifyPage();
            assert activity.updates==1;
            long start=SystemClock.now;
            for(int i=0;i<4;i++){SystemClock.now+=850;p.sample();}
            assert p.current.position==18400&&p.accepts(first,true,start);
            WatchMoment asking=p.current;
            p.toggle();
            assert p.matches(asking,false)&&!p.matches(asking,true);
            WatchMoment paused=p.current;
            SystemClock.now+=2000;p.sample();
            assert !p.current.playing&&p.current.position==18400;
            assert !p.accepts(first,true,start);
            p.toggle();SystemClock.now+=900;p.sample();
            assert p.current.playing&&p.current.position==19300;
            assert p.accepts(asking,false,start)&&p.accepts(paused,false,start);
            assert !p.accepts(asking,true,SystemClock.now)&&!p.accepts(paused,true,SystemClock.now);
            assert !p.accepts(first,true,start);
            WatchMoment pending=p.current;
            assert p.start("series","ep457",90000,false);
            assert !p.accepts(pending,false,SystemClock.now);
            assert !p.matches(asking,false)&&!p.matches(paused,false);
            assert p.start("video","av259",0,false);
            assert p.current.title.equals(WatchMoment.VIDEO);
            assert WatchListener.reads==before;
            p.reset();
            assert !p.on()&&p.current==null&&p.status().isEmpty();
        }
    }
    private static WatchSnapshot session(String name,String id,long ms){
        return WatchSnapshot.player("tv.danmaku.bilibilihd",name,WatchSnapshot.fromLink(id),
                true,ms,600000,1,SystemClock.now);
    }
    private static void automatic() throws Exception {
        try(WatchParty p=new WatchParty(new MainActivity())){
            assert p.start("auto","",-1,false);
            assert p.current.position==-1&&!p.current.playing;
            WatchMoment unknown=p.current;
            assert p.start("auto","",-1,false);
            assert !p.current.key.equals(unknown.key);
            WatchListener.media=session("第一章","ep123",5000);
            assert p.sample();
            long start=SystemClock.now;
            WatchMoment clip=p.current;
            assert WatchMoment.SERIES.equals(clip.title);
            for(int i=0;i<7;i++){SystemClock.now+=850;p.sample();}
            assert !p.accepts(clip,true,start)&&p.accepts(clip,false,start);
            for(long seek:new long[]{20000,120000,500}){
                clip=p.current;
                WatchListener.media=session("第一章","ep123",seek);
                assert p.sample();
                assert !p.accepts(clip,true,SystemClock.now)&&!p.accepts(clip,false,SystemClock.now);
            }
            clip=p.current;
            WatchListener.media=session("实拍","av888",0);
            assert p.sample()&&!p.accepts(clip,false,SystemClock.now);
            assert WatchMoment.VIDEO.equals(p.current.title);
            WatchListener.media=session("合辑","",0);
            assert p.start("video","av257?p=2",-1,false);
            assert new JSONObject(p.status()).getBoolean("linked");
            WatchListener.media=session("新标题","",2000);p.sample();
            assert !new JSONObject(p.status()).getBoolean("linked");
            WatchListener.media=WatchSnapshot.empty(false,false);p.sample();
            assert !p.current.playing&&p.current.position==-1;
        }
    }
    private static WatchMoment moment(String item,String name,long ms){
        return new WatchMoment(true,name,item,ms,true,3,"窗边有人","那句像在试探");
    }
    private static void history() throws Exception {
        Backlog journal=new Backlog(new File("."));
        for(String title:new String[]{"冬日来信","2026 雨季","账号 123456",""}){
            String run="run"+Math.abs(title.hashCode());
            WatchMoment early=moment("ep200",title,1234);
            WatchMoment now=moment("ep200",title,5000);
            WatchMoment later=moment("ep200",title,9000);
            WatchMoment other=moment("ep201",title,2300);
            WatchMoment unknown=moment("ep200",title,-1);
            assert !unknown.evidence().contains("窗边")&&!unknown.evidence().contains("试探");
            assert !now.evidence().contains("123456");
            journal.append(now.title,run,"这是哪","讲解","小河",early.stamp());
            journal.append(now.title,run,"","思考","好像下雨了",early.stamp());
            journal.append(now.title,run,"谁敲门","倾听","船长",later.stamp());
            journal.append(now.title,run,"另一集","倾听","远处的钟",other.stamp());
            journal.append(now.title,run,"不知时间","倾听","雾里",unknown.stamp());
            journal.append(WatchMoment.VIDEO,run,"另一个分类","讲解","隔离",early.stamp());
            journal.append(now.title,"another","另一个存档","讲解","隔离",early.stamp());
            List<Backlog.Entry> saved=journal.recent(now.title,run,20);
            assert saved.size()==5:title;
            List<DialogueContext.Round> live=now.history(saved,false,"接着说");
            assert live.size()==2:title+" saved="+saved.get(0).seen;
            assert live.get(0).answer.equals("小河")&&live.get(1).answer.equals("好像下雨了");
            List<DialogueContext.Round> aside=now.history(saved,true,"");
            assert aside.size()==1&&aside.get(0).player.isEmpty();
            List<DialogueContext.Round> recap=now.history(saved,false,"上一部呢");
            assert recap.size()==3&&recap.get(2).answer.endsWith("远处的钟");
            assert unknown.history(saved,false,"接着说").size()==1;
            assert later.history(saved,false,"接着说").size()==3;
        }
    }
    private static void limits() throws Exception {
        Backlog journal=new Backlog(new File("."));
        WatchMoment here=moment("av777/2","工作台",30000);
        WatchMoment part=moment("av777/1","工作台",15000);
        assert !part.key.equals(here.key);
        for(int i=0;i<16;i++){
            journal.append(here.title,"many",i%2==0?"":"真有用吗","倾听","片段"+i,here.stamp());
        }
        for(int i=0;i<6;i++)journal.append(here.title,"many","之前呢","倾听","旧集"+i,part.stamp());
        List<Backlog.Entry> saved=journal.recent(here.title,"many",32);
        List<DialogueContext.Round> chat=here.history(saved,false,"现在呢");
        assert chat.size()==8&&chat.get(0).answer.equals("片段8")&&chat.get(7).answer.equals("片段15");
        List<DialogueContext.Round> aside=here.history(saved,true,"上个视频");
        assert aside.size()==2&&aside.get(1).answer.equals("片段14");
        List<DialogueContext.Round> recall=here.history(saved,false,"上个视频也有吗");
        assert recall.size()==8&&recall.get(5).answer.equals("片段15");
        assert recall.get(6).answer.endsWith("旧集4")&&recall.get(7).answer.endsWith("旧集5");
    }
    public static void main(String[] args) throws Exception {
        if(!WatchPartyCheck.class.desiredAssertionStatus())throw new IllegalStateException("run with -ea");
        timing();silence();manual();automatic();history();limits();
        System.out.println("PASS manual sync, automatic sessions, wall/media clocks, seek, stale answers, disk recall and spoiler isolation");
    }
}
