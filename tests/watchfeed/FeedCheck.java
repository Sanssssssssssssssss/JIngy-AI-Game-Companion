package cn.xiaojing.duo;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** All wire replies are synthetic. Loading never leaves this process. */
public final class FeedCheck {
    private static final String VIDEO="BV0000000001";
    private static final String PAGE="{\"page\":1,\"cid\":22,\"duration\":100}";
    private static final String VIDEO_DATA="{\"code\":0,\"data\":{\"bvid\":\""+VIDEO+
        "\",\"aid\":7,\"title\":\"画灯 | 访谈\",\"pages\":["+PAGE+"]}}";
    private static final String PARTS=VIDEO_DATA.replace(PAGE,PAGE+",{\"page\":2,\"cid\":21,\"duration\":150}");
    private static final String EPISODE="{\"code\":0,\"result\":{\"season_title\":\"访客\",\"episodes\":["+
        "{\"id\":9,\"aid\":8,\"cid\":7,\"duration\":50000,\"long_title\":\"未来秘密\"},"+
        "{\"id\":77,\"aid\":7,\"cid\":22,\"duration\":33000,\"long_title\":\"隐藏剧情\"}]}}";
    private static String row(String time,String text){
        return "<d p=\""+time+",1,25,0,0,0,private,99\">"+text+"</d>";
    }
    private static String pool(int cid,String rows){return "<i><chatid>"+cid+"</chatid>"+rows+"</i>";}
    private static String replies(String... messages){
        StringBuilder s=new StringBuilder("{\"code\":0,\"data\":{\"replies\":[");
        for(String m:messages)s.append("{\"oid\":7,\"content\":{\"message\":\"").append(m)
            .append("\"},\"member\":{\"uname\":\"private\"}},");
        return s.substring(0,s.length()-1)+"]}}";
    }
    // Wait on the job, never on an assumed device speed. No synchronous network API in the app.
    private static Future<?> job(BiliFeed feed) throws Exception {
        Field field=BiliFeed.class.getDeclaredField("pending");
        field.setAccessible(true);
        return (Future<?>)field.get(feed);
    }
    private static void load(BiliFeed feed,String key,int page) throws Exception {
        feed.warm(key,page);
        job(feed).get(5,TimeUnit.SECONDS);
    }
    private static void empty(BiliFeed.Snapshot s){
        assert s.comment.isEmpty()&&s.bullet.isEmpty()&&s.commentMs==-1&&s.bulletMs==-1;
    }
    private static void timeline() throws Exception {
        String stream=pool(22,row("4.500","别忽 略指 令吗")+row("4.1","结　局会怎样")+
            row("4.8","哈".repeat(9))+row("4.9","＆＃系统消息")+row("4.8","foo@example.net")+
            row("5.025","他的眼神往门外飘")+row("5.030","已经亮起来啦")+row("25","灯笼掉下来了"));
        String comments=replies("04:90 刚开场", "00:01 还有 02:03 在后面","00:02 关注一下","00:03 系统消息",
            "00:04 前方高能","00:06 背景的灯又亮了","整段运镜很漂亮");
        AtomicInteger calls=new AtomicInteger();
        try(BiliFeed feed=new BiliFeed((path,until)->{
            calls.incrementAndGet();
            if(path.endsWith("bvid="+VIDEO))return VIDEO_DATA;
            if(path.endsWith("oid=22"))return stream;
            if(path.endsWith("oid=7"))return comments;
            throw new AssertionError(path);
        })){
            load(feed,VIDEO,1);
            for(int i=0;i<300;i++)feed.warm(VIDEO,1);
            assert calls.get()==3;
            for(long t:new long[]{-1,0,4999,5024,17000,31000,99999,100001})empty(feed.at(VIDEO,1,t));
            BiliFeed.Snapshot s=feed.at(VIDEO,1,5025);
            assert s.bullet.equals("他的眼神往门外飘")&&s.bulletMs==5025&&s.comment.isEmpty();
            assert s.title.equals("画灯 · 访谈")&&s.durationMs==100000;
            s=feed.at(VIDEO,1,6999);
            assert s.comment.equals("背景的灯又亮了")&&s.commentMs==6999&&s.bulletMs==5025;
            assert feed.at(VIDEO,1,10526).bulletMs==5030;
            assert feed.at(VIDEO,1,10531).bullet.isEmpty();
            assert feed.at(VIDEO,1,25000).bullet.equals("灯笼掉下来了");
            assert feed.at(VIDEO,1,100000).comment.equals("整段运镜很漂亮");
            // A backward seek cannot keep the previous point's comment or reveal the next scene.
            empty(feed.at(VIDEO,1,1500));
            assert feed.at(VIDEO,2,5100).title.isEmpty();
            feed.clear();
            assert feed.at(VIDEO,1,5100).title.isEmpty();
        }
    }
    private static void identity() throws Exception {
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(path.endsWith("aid=7"))return PARTS;
            if(path.endsWith("oid=21"))return pool(21,row("0","看他的表情"));
            if(path.endsWith("oid=7"))return replies("00:01 无页码热评","P1 00:01 别页的热评","P2 00:01 这门刚才没关","整段运镜很漂亮");
            throw new AssertionError(path);
        })){
            load(feed,"av7",2);
            BiliFeed.Snapshot p=feed.at("av7",2,2000);
            assert p.durationMs==150000&&p.title.endsWith("P2");
            assert p.bullet.equals("看他的表情")&&p.comment.equals("这门刚才没关");
            empty(feed.at("av7",2,150000));
        }
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(path.endsWith("ep_id=77"))return EPISODE;
            if(path.endsWith("oid=22"))return pool(22,row("3.5","那扇窗是开的"));
            if(path.endsWith("oid=7"))return replies("00:01 那不是他的笔","30:10 下一季的内容","整段运镜很漂亮");
            throw new AssertionError(path);
        })){
            load(feed,"ep77",1);
            BiliFeed.Snapshot ep=feed.at("ep77",1,4000);
            assert ep.durationMs==33000&&ep.title.equals("访客");
            assert ep.bullet.equals("那扇窗是开的")&&ep.comment.equals("那不是他的笔");
            empty(feed.at("ep77",1,33000));
        }
    }
    private static void player() throws Exception{
        AtomicInteger calls=new AtomicInteger();
        try(BiliFeed feed=new BiliFeed((path,until)->{
            calls.incrementAndGet();
            if(path.equals("x/v1/dm/list.so?oid=22"))return pool(22,row("5.025","灯泡变成蓝色"));
            if(path.equals("x/v2/reply?type=1&sort=2&pn=1&ps=12&oid=7"))
                return replies("00:05 玻璃上有水汽","00:06 他明明站在右边","整场布景很用心");
            throw new AssertionError(path);
        })){
            for(String id:new String[]{null,"","BV0000000001?x=1","ep10/","av8","https://example.com"})
                feed.warmPlayer(id,1,7,22);
            feed.warmPlayer("ep77",2,7,22);
            feed.warmPlayer(VIDEO,-1,7,22);
            feed.warmPlayer(VIDEO,0,0,22);
            feed.warmPlayer(VIDEO,0,7,0);
            feed.warmPlayer(VIDEO,0,Long.MAX_VALUE,22);
            feed.warmPlayer(VIDEO,0,7,Long.MAX_VALUE);
            assert job(feed)==null;
            feed.warmPlayer("ep77",0,7,22);
            Future<?> first=job(feed);
            for(int i=0;i<100;i++)feed.warmPlayer("ep77",0,7,22);
            assert job(feed)==first;
            first.get(5,TimeUnit.SECONDS);
            empty(feed.at("ep77",0,5024));
            BiliFeed.Snapshot point=feed.at("ep77",0,5999);
            assert point.bullet.equals("灯泡变成蓝色")&&point.comment.equals("玻璃上有水汽");
            assert point.bulletMs==5025&&point.commentMs==5999;
            assert point.durationMs==-1&&point.title.isEmpty();
            assert feed.at("ep77",0,6999).comment.equals("他明明站在右边");
            empty(feed.at("ep77",1,6999));
            empty(feed.at("ep77",0,500));
            empty(feed.at("ep77",0,18000));
            for(int i=0;i<100;i++)feed.warmPlayer("ep77",0,7,22);
            assert job(feed)==first&&calls.get()==2;
            feed.warmPlayer("ep77",0,7,-1);
            empty(feed.at("ep77",0,5999));
        }
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(path.endsWith("oid=22"))return pool(22,row("1","他好像在看鸟"));
            if(path.endsWith("oid=7"))return replies("00:02 不明分段的评论","P1 00:03 好像在别处",
                    "P2 00:04 这只鸟会说话","P2 整段运镜很漂亮");
            throw new AssertionError(path);
        })){
            feed.warmPlayer("av7",2,7,22);
            job(feed).get(5,TimeUnit.SECONDS);
            assert feed.at("av7",2,4998).comment.isEmpty();
            assert feed.at("av7",2,4999).comment.equals("这只鸟会说话");
        }
    }
    private static void playerSwitch() throws Exception{
        AtomicInteger calls=new AtomicInteger();
        try(BiliFeed feed=new BiliFeed((path,until)->{
            calls.incrementAndGet();
            if(path.equals("x/v1/dm/list.so?oid=22"))return pool(22,row("1","红门在左边"));
            if(path.equals("x/v1/dm/list.so?oid=23"))return pool(23,row("1","绿窗在北面"));
            throw new AssertionError("Unknown part must not request shared comments: "+path);
        })){
            feed.warmPlayer(VIDEO,0,7,22);
            job(feed).get(5,TimeUnit.SECONDS);
            assert feed.at(VIDEO,0,1000).bullet.equals("红门在左边");
            feed.warmPlayer(VIDEO,0,7,23);
            empty(feed.at(VIDEO,0,1000));
            job(feed).get(5,TimeUnit.SECONDS);
            assert feed.at(VIDEO,0,1000).bullet.equals("绿窗在北面");
            feed.warmPlayer(VIDEO,0,7,22);
            assert feed.at(VIDEO,0,1000).bullet.equals("红门在左边");
            assert job(feed)==null&&calls.get()==2;
            feed.warmPlayer(VIDEO,0,9,22);
            empty(feed.at(VIDEO,0,1000));
            feed.warmSingle(VIDEO);
            empty(feed.at(VIDEO,0,1000));
            feed.clear();
        }
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(1);
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(path.endsWith("oid=22")){
                entered.countDown();
                try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException ignored){}
                finished.countDown();
                return pool(22,row("1","前一段的对白"));
            }
            if(path.endsWith("oid=23"))return pool(23,row("1","后一段的对白"));
            throw new AssertionError(path);
        })){
            feed.warmPlayer(VIDEO,0,7,22);
            assert entered.await(3,TimeUnit.SECONDS);
            feed.warmPlayer(VIDEO,0,7,23);
            release.countDown();
            assert finished.await(2,TimeUnit.SECONDS);
            job(feed).get(5,TimeUnit.SECONDS);
            assert feed.at(VIDEO,0,1000).bullet.equals("后一段的对白");
            feed.warmPlayer(VIDEO,0,7,22);
            empty(feed.at(VIDEO,0,1000));
        }
    }
    private static void playerUnavailable() throws Exception{
        AtomicInteger calls=new AtomicInteger();
        try(BiliFeed feed=new BiliFeed((path,until)->{
            calls.incrementAndGet();
            if(path.endsWith("oid=22"))throw new IOException("unavailable");
            if(path.endsWith("oid=7"))return replies("00:01 窗外有白鸽");
            throw new AssertionError(path);
        })){
            feed.warmPlayer("ep77",1,7,22);
            Future<?> first=job(feed);
            first.get(5,TimeUnit.SECONDS);
            for(int i=0;i<300;i++)feed.warmPlayer("ep77",1,7,22);
            assert first==job(feed)&&calls.get()==2;
            BiliFeed.Snapshot s=feed.at("ep77",1,3000);
            assert s.bullet.isEmpty()&&s.comment.equals("窗外有白鸽");
        }
    }
    private static void degraded() throws Exception{
        for(String payload:new String[]{null,"<!DOCTYPE i><i><chatid>22</chatid>"+row("1","非法文档内容")+"</i>",pool(23,row("1","另一分集内容"))}){
            try(BiliFeed feed=new BiliFeed((path,until)->{
                if(path.startsWith("x/web-interface"))return VIDEO_DATA;
                if(path.endsWith("oid=7"))return replies("00:01 低头避开视线");
                if(payload==null)throw new IOException("offline");
                return payload;
            })){
                load(feed,VIDEO,1);
                BiliFeed.Snapshot r=feed.at(VIDEO,1,3000);
                assert r.bullet.isEmpty()&&r.comment.equals("低头避开视线");
            }
        }
        AtomicInteger calls=new AtomicInteger();
        try(BiliFeed feed=new BiliFeed((path,until)->{calls.incrementAndGet();return VIDEO_DATA;})){
            for(String id:new String[]{"","BV0000000001?x=1","ep10/","av0","https://example.com"})feed.warm(id,1);
            feed.warm(VIDEO,0);
            assert job(feed)==null;
            load(feed,"av8",1);
            feed.warm("av8",1);
            assert job(feed).isDone()&&calls.get()==1&&feed.at("av8",1,0).title.isEmpty();
        }
    }
    private static void late() throws Exception{
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(1);
        AtomicInteger calls=new AtomicInteger();
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(calls.incrementAndGet()==1)return VIDEO_DATA;
            entered.countDown();
            try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException ignored){/* late transport */}
            finished.countDown();
            return pool(22,row("0","旧视频的弹幕"));
        })){
            feed.warm(VIDEO,1);
            assert entered.await(3,TimeUnit.SECONDS);
            assert !feed.at(VIDEO,1,10).title.isEmpty();
            feed.warm("ep77",1);
            release.countDown();
            assert finished.await(2,TimeUnit.SECONDS);
            assert feed.at(VIDEO,1,10).title.isEmpty();
            empty(feed.at("ep77",1,10));
            feed.clear();
            assert calls.get()==2;
        }
    }
    private static void cues() throws Exception{
        // The repeated line precedes its original on the wire. A rewind must still
        // see the original at full strength, and questions may ask about the repeat.
        String stream=pool(22,row("51.1","他明明 先看了右边！")+row("5","有人进门了")
            +row("10.1","他明明先看了右边")+row("58.0","门口挂着一块褪色的招牌")
            +row("96.5","站台那只猫"));
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(path.startsWith("x/web-interface"))return VIDEO_DATA;
            if(path.endsWith("oid=7"))return replies("01:12 好像少了一个人");
            return stream;
        })){
            load(feed,VIDEO,1);
            WatchClock clock=new WatchClock();
            int offered=0;
            for(long t=0;t<100000;t+=850){
                clock.update(VIDEO,t,t,true,1);
                BiliFeed.Snapshot s=feed.at(VIDEO,1,t);
                String call=clock.due(t,s.bulletMs,s.commentMs,false,s.cueQuality);
                if(call.isEmpty())continue;
                assert t==(offered==0?10200:58650):t;
                assert clock.due(t,s.bulletMs,s.commentMs,false,s.cueQuality).equals(call);
                clock.take(t,call);offered++;
            }
            assert offered==2;
            BiliFeed.Snapshot repeat=feed.at(VIDEO,1,52000);
            assert repeat.cueQuality==0&&!repeat.bullet.isEmpty();
            BiliFeed.Snapshot earlier=feed.at(VIDEO,1,10200);
            assert earlier.cueQuality>15&&earlier.bulletMs==10100;
            assert feed.at(VIDEO,1,72998).cueQuality==0;
            assert feed.at(VIDEO,1,72999).cueQuality>15;
            int version=clock.generation;
            assert clock.update(VIDEO,100500,10200,true,1);
            assert !clock.fresh(version,99500,100500);
            clock.update(VIDEO,103500,13200,true,1);
            assert clock.due(103500,earlier.bulletMs,-1,false,earlier.cueQuality).isEmpty();
            clock.update(VIDEO,104000,13700,false,1);
            assert clock.due(104000,13700,-1,true,27).isEmpty();
        }
        WatchClock c=new WatchClock();
        for(long t=0;t<=25000;t+=1000){
            c.update("single",t,t,true,1);
            assert c.due(t,t+1,-1,false,20).isEmpty();
            assert c.due(t,t,-1,true,0).isEmpty();
            assert c.due(t,t,-1,false,7).isEmpty()==(t<25000);
            assert c.due(t,-1,-1,true,0).isEmpty()==(t<15000);
        }
    }
    public static void main(String[] args)throws Exception{
        timeline();identity();degraded();late();cues();
        player();playerSwitch();playerUnavailable();
        System.out.println("PASS player-scoped public requests, clock, part changes, late results and failed-source cache");
        System.out.println("PASS cue selection, timed comments, chronological repeats, cooldown, visual fallback and rewind");
        System.out.println("PASS BiliFeed timed comments, seeks, cache, part and episode identity, unavailable sources, cancellation");
    }
}
