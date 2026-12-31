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
    private static void calibration() throws Exception {
        int reads=WatchListener.reads;
        try(WatchParty p=new WatchParty(new MainActivity())){
            assert p.start("video","av259",10000,false);
            long expected=10000;
            for(int rate:new int[]{50,75,100,125,150,200}){
                WatchListener.media=session("另一窗口","av881",60000);
                p.speed(rate);
                assert p.current.position==expected&&new JSONObject(p.status()).getInt("rate")==rate;
                SystemClock.now+=1600;
                expected+=16L*rate;
                assert !p.sample()&&!p.sourceChanged()&&p.current.position==expected;
            }
            p.speed(900);
            SystemClock.now+=250;
            p.toggle();
            expected+=500;
            assert !p.current.playing&&p.current.position==expected;
            WatchMoment stale=p.current;
            SystemClock.now+=800;
            p.speed(75);
            assert p.shift(-5)&&!p.current.playing&&p.current.position==expected-5000;
            assert !p.matches(stale,false);
            stale=p.current;
            assert p.calibrate(stale.position+50)&&!p.matches(stale,false);
            assert !p.align("bogus",1010,false)&&p.current.position==stale.position+50;
            assert p.align("series",1200,false)&&!p.current.playing&&p.current.position==1200;
            assert "一起追番".equals(p.current.title)&&"series".equals(new JSONObject(p.status()).getString("shelf"));
            assert p.align("auto",1450,false)&&"一起看视频".equals(p.current.title);
            assert p.calibrate(1800)&&p.shift(-5)&&p.current.position==0;
            assert !p.shift(1)&&!p.calibrate(-1)&&!p.calibrate(360000000);
            SystemClock.now+=1500;
            p.toggle();
            assert p.current.playing&&p.current.position==0;
            SystemClock.now+=1200;
            assert p.shift(5)&&p.current.position==5900&&p.current.playing;
            SystemClock.now+=1000;
            p.sample();
            assert p.current.position==6650;
            assert WatchListener.reads==reads&&!p.sourceChanged();
            // Test audience withdrawal without a public ID or a network request.
            WatchListener.media=WatchSnapshot.empty(false,false);
            assert p.start("auto","",-1,false);
            assert !p.calibrate(500)&&!p.shift(5);
            p.audience(true);
            stale=p.current;
            assert new JSONObject(p.status()).getBoolean("publicData");
            p.audience(false);
            assert !new JSONObject(p.status()).getBoolean("publicData")&&!p.matches(stale,false);
        }
    }
    private static void sources() throws Exception {
        try(WatchParty p=new WatchParty(new MainActivity())){
            WatchListener.media=session("同一部","av251",7000);
            assert p.start("auto","",-1,false)&&!p.sourceChanged();
            WatchMoment prior=p.current;
            String legacy=PlaySessions.key("av251/1").substring(0,12).replaceAll("[0-9_-]","X");
            assert prior.key.equals(legacy);
            WatchSnapshot id=WatchSnapshot.fromLink("av251");
            for(int i=0;i<2;i++){
                // Switch apps, then replace the player in the same app. Keep the playhead.
                WatchListener.media=WatchSnapshot.player("tv.danmaku.bili","同一部",id,true,
                        7000,600000,1,SystemClock.now,new Object());
                assert p.sample()&&p.sourceChanged()&&prior.key.equals(p.current.key);
                assert !p.matches(prior,true)&&!p.matches(prior,false);
                prior=p.current;
                assert !p.sample()&&!p.sourceChanged()&&p.matches(prior,false);
            }
            WatchListener.media=session("没有公开编号","",7000);
            assert p.start("auto","av702",-1,false);
            assert new JSONObject(p.status()).getBoolean("linked");
            prior=p.current;
            WatchListener.media=WatchSnapshot.empty(false,false);
            assert p.sample()&&p.sourceChanged()&&!p.matches(prior,false);
            assert !new JSONObject(p.status()).getBoolean("linked");
            WatchMoment unidentified=p.current;
            assert !p.sample()&&!p.sourceChanged()&&p.current.key.equals(unidentified.key);
            WatchListener.media=session("第一幕","av774",10000);p.sample();
            WatchListener.media=WatchSnapshot.empty(false,false);p.sample();
            assert !p.current.key.equals(unidentified.key);
            String prefix=String.join("",java.util.Collections.nCopies(90,"远航"));
            WatchListener.media=session(prefix+"第六集","",2000);
            p.sample();
            prior=p.current;
            WatchListener.media=session(prefix+"第七集","",4000);
            assert p.sample()&&!p.sourceChanged()&&!prior.key.equals(p.current.key);
            assert prior.name.equals(p.current.name)&&p.current.name.length()<=60;
            Backlog.Entry previous=new Backlog.Entry(1,new org.json.JSONArray().put(1).put("刚才说了什么")
                    .put("讲解").put("上一集的回答").put(prior.stamp()));
            assert !new WatchMemory(p.current).atPlayhead(previous.seen);
        }finally{WatchListener.media=WatchSnapshot.empty(false,false);}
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
            assert unknown.bullet.isEmpty()&&unknown.comment.isEmpty();
            assert !now.stamp().contains("123456");
            journal.append(now.title,run,"另一集","倾听","远处的钟",other.stamp());
            journal.append(now.title,run,"这是哪","讲解","小河",early.stamp());
            journal.append(now.title,run,"","思考","好像下雨了",early.stamp());
            journal.append(now.title,run,"谁敲门","倾听","船长",later.stamp());
            journal.append(now.title,run,"不知时间","倾听","雾里",unknown.stamp());
            journal.append(WatchMoment.VIDEO,run,"另一个分类","讲解","隔离",early.stamp());
            journal.append(now.title,"another","另一个存档","讲解","隔离",early.stamp());
            List<Backlog.Entry> saved=journal.recent(now.title,run,20);
            assert saved.size()==5:title;
            assert visible(now,saved)==2;
            assert visible(unknown,saved)==1;
            assert visible(later,saved)==3;
            assert visible(other,saved)==1;
            assert !new WatchMemory(now).atPlayhead(null);
            String ambient=WatchMemory.search(saved,now,"",true);
            assert ambient.contains("好像下雨了")&&!ambient.contains("这是哪")&&!ambient.contains("远处的钟");
        }
    }
    private static long visible(WatchMoment m,List<Backlog.Entry> saved){
        WatchMemory scope=new WatchMemory(m);
        return saved.stream().filter(e->scope.atPlayhead(e.seen)).count();
    }
    private static void limits() throws Exception {
        Backlog journal=new Backlog(new File("."));
        WatchMoment here=moment("av777/2","工作台",30000);
        WatchMoment part=moment("av777/1","工作台",15000);
        assert !part.key.equals(here.key);
        for(int i=0;i<6;i++)journal.append(here.title,"many","之前呢","倾听","旧集"+i,part.stamp());
        for(int i=0;i<16;i++){
            journal.append(here.title,"many",i%2==0?"":"真有用吗","倾听","片段"+i,here.stamp());
        }
        List<Backlog.Entry> saved=journal.recent(here.title,"many",32);
        assert visible(here,saved)==16&&visible(part,saved)==6;
        assert WatchMemory.search(saved,here,"旧集",false).contains("旧集4");
        assert !WatchMemory.search(saved,here,"旧集",true).contains("旧集4");
    }
    private static String recall(WatchMoment clip,Backlog journal,String run,String terms){
        return WatchMemory.search(journal.recent(clip.title,run,Backlog.CAPACITY),clip,terms,false);
    }
    private static void rewind(){
        Backlog journal=new Backlog(new File("."));
        WatchMoment a=moment("ep317","伞铺 第1集 雨天",5000),b=moment("ep318","伞铺 第2集 雪天",6000);
        WatchMoment later=moment("ep317",a.name,32000),unknown=moment("ep318",b.name,-1);
        journal.append(a.title,"loop","看见雨伞了","倾听","还没撑开",a.stamp());
        assert recall(b,journal,"loop","雨伞").contains("还没撑开");
        journal.append(a.title,"loop","雨伞改叫星船","倾听","后面的梗",later.stamp());
        journal.append(a.title,"loop","雨伞就叫纸桥","倾听","换集了",b.stamp());
        journal.append(a.title,"loop","看不清","倾听","未知进度",unknown.stamp());
        journal.append(a.title,"loop","拉回来了","倾听","又是这把伞",a.stamp());
        journal.append(a.title,"loop","非法时间","倾听","坏标记",a.key+"·00:78 ·雨天");
        journal.append(a.title,"loop","游戏档","倾听","别的场景","上屏出现了雨伞");
        List<Backlog.Entry> saved=journal.recent(a.title,"loop",20);
        assert visible(a,saved)==2&&visible(b,saved)==1&&visible(unknown,saved)==1;
        String hit=WatchMemory.search(saved,a,"",false);
        assert hit.contains("还没撑开")&&hit.contains("又是这把伞");
        assert !hit.contains("后面的梗")&&!hit.contains("坏标记")&&!hit.contains("别的场景"):hit;
    }
    private static void sameSecond(){
        Backlog journal=new Backlog(new File("."));
        WatchMoment now=moment("ep807","花店",5010);
        WatchMoment later=moment("ep807","花店",5875);
        journal.append(now.title,"fraction","旧记录","倾听","问路",now.key+"·00:04 ·花店");
        journal.append(now.title,"fraction","刚才谁来过","倾听","青禾",now.stamp());
        journal.append(now.title,"fraction","后来呢","倾听","阿紫",later.stamp());
        journal.append(now.title,"fraction","错行","倾听","坏时间",now.key+"·00:05.1 ·花店");
        String hit=recall(now,journal,"fraction","");
        assert hit.contains("问路")&&hit.contains("青禾")&&!hit.contains("阿紫")&&!hit.contains("坏时间"):hit;
        assert recall(later,journal,"fraction","阿紫").contains("阿紫");
    }
    private static void retrieval() throws Exception {
        List<Backlog.Entry> rows=new java.util.ArrayList<>();
        WatchMoment now=moment("ep510","修理铺",3010);
        WatchMoment future=moment("ep510","修理铺",3011);
        String first=now.stamp();
        for(int i=0;i<500;i++){
            String q=i==0?"搪瓷杯我看在老许那儿。":i==1?"说反了，其实在阿静手里。":"瓷杯";
            String a=i==0?"老许呀。":i==1?"记下了。":"这批杯子花纹一样。";
            rows.add(new Backlog.Entry(i+1,new org.json.JSONArray().put(20+i).put(q).put("倾听").put(a).put(first)));
        }
        rows.add(new Backlog.Entry(501,new org.json.JSONArray().put(520).put("搪瓷杯").put("倾听").put("未来线索").put(future.stamp())));
        String question="一开头那个搪瓷杯到底在谁手上？";
        String result=WatchMemory.search(rows,now,question,false);
        String[] lines=result.split("\n");
        assert result.length()<=12000&&lines[0].startsWith("【近似】")&&lines[0].contains("老许");
        assert lines[1].startsWith("【相邻】")&&lines[1].contains("阿静");
        assert result.contains("阿静")&&!result.contains("未来线索");
        assert WatchMemory.search(rows,now,"搪瓷杯",false).startsWith("【命中】");
        assert !WatchMemory.search(rows,now,question,true).contains("阿静");
    }
    private static void callback() throws Exception {
        long first=java.time.LocalDateTime.of(2026,12,9,22,0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        WatchMoment here=moment("ep510","修理铺",3010);
        WatchMoment future=moment("ep510","修理铺",3011);
        WatchMoment other=moment("ep511","修理铺",3010);
        List<Backlog.Entry> rows=new java.util.ArrayList<>();
        rows.add(new Backlog.Entry(1,new org.json.JSONArray().put(first).put("说好叫它糖罐！").put("得意").put("给你那只。").put(here.stamp())));
        for(int i=2;i<34;i++)
            rows.add(new Backlog.Entry(i,new org.json.JSONArray().put(first+i).put("").put("倾听").put(i==3?"来了。":"").put(here.stamp())));
        rows.add(new Backlog.Entry(34,new org.json.JSONArray().put(first+30000).put("改啦，叫盐罐。").put("害羞").put("记反了。").put(here.stamp())));
        rows.add(new Backlog.Entry(35,new org.json.JSONArray().put(first+31L*86400000).put("我们回来啦").put("开心").put("一月了。").put(here.stamp())));
        for(WatchMoment clip:new WatchMoment[]{null,here}){
            String found=WatchMemory.search(rows,clip,"糖罐",false);
            assert found.contains("糖罐")&&found.indexOf("盐罐")>found.indexOf("糖罐"):found;
            assert found.contains("2026-12-09 22:00")&&found.contains("害羞")&&!found.contains("一月了"):found;
            String back=WatchMemory.search(rows,clip,"盐罐",false);
            assert back.contains("糖罐")&&back.contains("2027-01-09"):back;
            assert !WatchMemory.search(rows,clip,"",true).contains("罐");
        }
        // A removed row, a different episode or a one millisecond rewind
        // breaks the chain even if the next player turn is visible by itself.
        for(WatchMoment cut:new WatchMoment[]{other,future,null}){
            if(cut==null)rows.remove(8);
            else rows.set(8,new Backlog.Entry(9,new org.json.JSONArray().put(first+9).put("").put("倾听").put("").put(cut.stamp())));
            assert !WatchMemory.search(rows,here,"糖罐",false).contains("盐罐");
        }
    }
    private static void longRun(boolean series){
        Backlog journal=new Backlog(new File("."));
        WatchMoment older=new WatchMoment(series,"山谷","oak",85000,true,1,"","");
        WatchMoment prev=new WatchMoment(series,series?"海上 第1集 远航":"远航","boat",45000,true,1,"","");
        WatchMoment now=new WatchMoment(series,series?"海上 第2集 日落":"日落","dusk",16000,true,1,"","");
        String title=now.title,run=series?"longShow":"longVideo";
        journal.append(title,run,"纸船就叫大鲸鱼","开心","山谷的船",older.stamp());
        journal.append(title,run,"这只纸船就叫漏斗","倾听","漏不漏呀",prev.stamp());
        journal.append(title,run,"纸船改叫饭碗","开心","那我端稳了",prev.stamp());
        journal.append(title,run,"纸船的外号叫什么？","思考","猜错的绰号",prev.stamp());
        journal.append(title,run,"这棵松树就叫门卫","开心","门卫打瞌睡",prev.stamp());
        for(int i=0;i<24;i++)journal.append(title,run,"今天下雨","倾听","下雨"+i,prev.stamp());
        journal.append(title,run,"纸船改叫手机 13800001111","倾听","私人信息",prev.stamp());
        journal.append(title,"private","纸船改叫乌云","倾听","其他存档",prev.stamp());
        journal.append("掌机游戏",run,"纸船改叫石头","倾听","游戏记忆",prev.stamp());
        journal.append(series?WatchMoment.VIDEO:WatchMoment.SERIES,run,"纸船改叫南瓜","倾听","其他分类",prev.stamp());
        String longLine=String.join("",java.util.Collections.nCopies(54,"云在飘"));
        for(int i=0;i<1032;i++)journal.append(title,run,i>=1024?longLine:"天气如何","倾听","现在"+i,now.stamp());
        Backlog.barrier();
        long start=System.nanoTime();
        String hit=recall(now,journal,run,"纸船");
        long cold=System.nanoTime()-start;
        assert hit.contains("漏斗")&&hit.indexOf("饭碗")>hit.indexOf("漏斗"):hit;
        assert hit.contains("【其他片段】")&&!hit.contains("其他存档")&&!hit.contains("其他分类"):hit;
        assert !hit.contains("乌云")&&!hit.contains("南瓜")&&!hit.contains("游戏")&&!hit.contains("私人")&&!hit.contains("下雨"):hit;
        assert java.util.Arrays.stream(hit.split("\n")).anyMatch(row->row.startsWith("【相邻】")&&row.contains("门卫"));
        assert hit.contains("大鲸鱼")&&hit.contains("远航");
        assert recall(now,journal,run,"").contains("现在1031");
        int[] checks={0};
        assert journal.fetch(title,run,0,Backlog.CAPACITY,()->++checks[0]>=6).isEmpty();
        assert checks[0]>=6;
        System.out.printf(java.util.Locale.ROOT,"%s depth>1024 first_recall_ms=%.2f%n",title,cold/1e6);
        journal.delete(title,run);
        assert journal.recent(title,run,1).isEmpty();
    }
    private static void peakAfterScan(){
        WatchClock c=new WatchClock();
        for(long t=0;t<=15000;t+=1000)c.update("a",t,t,true,1);
        String scan=c.due(15000,-1,-1,true,0,0);
        assert !scan.isEmpty();
        c.probe(15000,scan);
        for(long t=16000;t<=19000;t+=1000)c.update("a",t,t,true,1);
        assert c.due(19599,19000,-1,true,14,1).isEmpty();
        c.update("a",19600,19600,true,1);
        String burst=c.due(19600,19000,-1,true,14,1);
        assert scan.endsWith(".")&&burst.equals(scan.substring(0,scan.length()-1)+"!");
        assert c.glance(19600,burst,1,14);
        assert !c.glance(19680,burst,1,14);
        assert c.due(19680,19000,-1,true,14,1).equals(burst);
        for(boolean visual:new boolean[]{false,true}){
            WatchClock busy=new WatchClock();
            int count=0;
            for(long t=0;t<120000;t+=1000){
                busy.update("a",t,t,true,1);
                String check=busy.due(t,t,-1,visual,8,0);
                if(check.isEmpty())continue;
                assert t==15000+count*60000:t;
                assert !busy.glance(t,check,0,8);
                busy.probe(t,check);
                count++;
            }
            assert count==2:count;
        }
        c.probe(19600,burst);
        c.take(21800,burst);
        for(long t=20000;t<=40000;t+=1000)c.update("a",t,t,true,1);
        assert c.due(40000,39500,-1,true,27,2).isEmpty();
        c.player(40500);
        for(long t=41000;t<=64000;t+=1000)c.update("a",t,t,true,1);
        assert c.due(64000,63500,-1,true,27,2).isEmpty();
        assert !c.due(64500,63500,-1,true,27,2).isEmpty();
        int prior=c.generation;
        c.update("a",65000,65000,false,1);
        assert !c.fresh(prior,64500,65000)&&c.due(65000,64500,-1,true,27,2).isEmpty();
    }
    private static void voiceAfterSubtitle(){
        for(float speed:new float[]{1f,1.25f,2f}){
            WatchClock c=new WatchClock();
            c.update("a",0,12000,true,speed);
            int v=c.generation;
            for(int ms=1000;ms<=5000;ms+=1000)c.update("a",ms,12000+Math.round(speed*ms),true,speed);
            assert !c.fresh(v,0,5300);
            assert c.voice(v,0,5300,4343,10582,12000)==(speed==1);
            assert c.voice(v,0,5200,-1,-1,12000);
            assert !c.voice(v,0,5300,-1,10582,12000);
            assert !c.voice(v,0,5300,4300,12001,12000);
            assert !c.voice(v,0,5300,4300,9400,12000);
            assert !c.voice(v,0,5300,4100,10582,12000);
            assert !c.voice(v,0,5421,4600,10582,12000);
            c.update("a",5300,17300,false,speed);
            assert !c.voice(v,0,5320,4343,10582,12000);
            c.update("a",5310,17300,true,speed);
            assert !c.voice(v,0,5320,4343,10582,12000);
            c.update("b",5320,17300,true,speed);
            assert !c.voice(v,0,5330,4343,10582,12000);
        }
    }
    public static void main(String[] args) throws Exception {
        voiceAfterSubtitle();
        peakAfterScan();
        if(!WatchPartyCheck.class.desiredAssertionStatus())throw new IllegalStateException("run with -ea");
        timing();silence();manual();calibration();sources();automatic();history();limits();
        rewind();sameSecond();retrieval();callback();longRun(true);longRun(false);
        System.out.println("PASS episode/video search terms, private rows, run isolation, rewind, cancellation and erasure");
        System.out.println("PASS manual sync, automatic sessions, wall/media clocks, seek, stale answers and same-item playhead bounds");
    }
}
