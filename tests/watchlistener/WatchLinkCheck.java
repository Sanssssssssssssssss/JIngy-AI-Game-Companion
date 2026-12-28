package cn.xiaojing.duo;

import android.os.SystemClock;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic player events after the Android receiver has authenticated their sender. */
public final class WatchLinkCheck {
    private static final String BV="BVab42cd79xy";
    private static WatchSnapshot player(long ep,int part,long position,boolean playing,float rate){
        return WatchSnapshot.linked(" 北站的雨 ",BV,237,ep,part,position,120000,playing,rate,SystemClock.now);
    }
    private static void snapshot(){
        WatchSnapshot ep=player(77,4,1000,true,1);
        assert ep.mediaId.equals("ep77")&&ep.page==1&&ep.title.equals("北站的雨");
        assert ep.active&&!ep.granted&&ep.connected;
        assert ep.sameSource(ep.at(SystemClock.now+850))&&!ep.at(SystemClock.now+850).granted;
        assert player(0,0,1000,true,1).mediaId.equals(BV)&&player(0,0,1000,true,1).page==0;
        WatchSnapshot av=WatchSnapshot.linked(null,null,237,0,2,600,0,true,.5f,SystemClock.now);
        assert av.mediaId.equals("av237")&&av.page==2&&av.title.isEmpty()&&av.durationMs==-1;
        assert av.at(SystemClock.now+800).positionMs==1000;
        assert WatchSnapshot.linked("片名","https://example.invalid/",0,0,0,0,0,true,1,SystemClock.now)==null;
        for(float speed:new float[]{0,-1,17,Float.NaN,Float.POSITIVE_INFINITY})
            assert player(0,2,500,true,speed)==null;
        assert player(0,-1,0,true,1)==null&&player(0,10001,0,true,1)==null;
        assert player(0,1,-1,true,1)==null&&player(0,1,121501,true,1)==null;
        WatchSnapshot end=player(0,1,119900,true,2).at(SystemClock.now+500);
        assert end.positionMs==120000&&!end.playing;
    }
    private static Future<?> job(BiliFeed feed)throws Exception{
        java.lang.reflect.Field field=BiliFeed.class.getDeclaredField("pending");
        field.setAccessible(true);
        return (Future<?>)field.get(feed);
    }
    private static boolean canAsk(WatchParty p,JSONObject shown)throws Exception{
        return p.acceptsQuestion(shown.getString("group"),shown.getString("item"),shown.getInt("generation"));
    }
    private static void clockAndHistory()throws Exception{
        int reads=WatchListener.reads;
        BiliFeed feed=new BiliFeed((path,until)->{throw new AssertionError("Public data is off");});
        try(WatchParty p=new WatchParty(new MainActivity(),feed)){
            p.link(player(0,2,4000,true,1.5f),237,41,false,false);
            p.sample();
            WatchMoment original=p.current;
            JSONObject status=new JSONObject(p.status());
            assert p.linked()&&p.duo()&&status.getBoolean("internal")&&!status.getBoolean("manual");
            assert canAsk(p,status);
            assert !p.acceptsQuestion(WatchMoment.SERIES,original.key,original.generation);
            assert !p.acceptsQuestion(original.title,original.key,original.generation+1);
            assert original.title.equals(WatchMoment.VIDEO)&&original.name.equals("北站的雨");
            // A clock alone cannot trigger a model turn, even after the visual cooldown.
            for(int i=1;i<=20;i++){
                SystemClock.now+=1000;
                if(i%2==0)p.link(player(0,2,4000+1500*i,true,1.5f),237,41,false,false);
                assert !p.sample()&&p.current.position==4000+1500*i;
                assert p.cue(false).isEmpty()&&p.current.bullet.isEmpty()&&p.current.comment.isEmpty();
            }
            assert WatchListener.reads==reads&&job(feed)==null;
            WatchMoment before=p.current;
            p.link(player(0,2,34000,false,1.5f),237,41,false,false);
            p.sample();SystemClock.now+=750;p.sample();
            assert !p.current.playing&&p.current.position==34000;
            assert !p.matches(before,true)&&p.matches(before,false):"Pausing only cancels spontaneous remarks";
            assert canAsk(p,status):"The screen may not have received the pause yet";
            p.link(player(0,2,34000,true,.5f),237,41,false,false);
            p.sample();SystemClock.now+=1000;p.sample();
            assert p.current.position==34500&&p.matches(before,false)&&!p.matches(before,true);
            assert canAsk(p,status);
            WatchMoment ahead=p.current;
            p.link(player(0,2,34000,true,.5f),237,41,false,false);
            assert p.sample()&&!p.matches(ahead,false)&&!p.matches(ahead,true);
            assert !canAsk(p,status):"A retry from before the rewind expired";
            p.link(player(0,2,60000,true,1),237,41,false,false);
            assert p.sample()&&!p.matches(before,false);
            WatchMoment first=p.current;
            Backlog.Entry prior=new Backlog.Entry(1,new JSONArray().put(1).put("车站叫什么？")
                    .put("讲解").put("雨桥站").put(first.stamp()));
            for(int page:new int[]{2,0}){
                // Keep BV, displayed name and time identical. Only the cid changes.
                JSONObject shown=new JSONObject(p.status());
                p.link(player(0,page,60000,true,1),237,42,false,false);
                assert p.sample()&&!first.key.equals(p.current.key)&&!p.matches(first,false);
                // The player update wins the main queue. The delayed ask then
                // samples B a second time, before JavaScript has heard about B.
                assert !p.sample()&&!canAsk(p,shown)&&canAsk(p,new JSONObject(p.status()));
                assert p.current.history(Collections.singletonList(prior),false,"叫什么？").isEmpty();
                p.link(player(0,page,60100,true,1),237,41,false,false);
                assert p.sample()&&first.key.equals(p.current.key)&&!p.matches(first,true);
                assert !canAsk(p,shown):"A to B to A cannot revive an old question";
                assert p.current.history(Collections.singletonList(prior),false,"叫什么？").size()==1;
            }
            p.link(player(77,1,60100,true,1),237,41,true,false);
            assert p.sample()&&p.current.title.equals(WatchMoment.SERIES)&&!p.matches(first,false);
            WatchMoment episode=p.current;
            JSONObject shown=new JSONObject(p.status());
            p.link(player(78,1,60100,true,1),237,41,true,false);
            assert p.sample()&&!p.matches(episode,false);
            assert !canAsk(p,shown);
            WatchMoment leaving=p.current;
            JSONObject last=new JSONObject(p.status());
            p.reset();
            assert !p.linked()&&!p.on()&&p.current==null&&p.status().isEmpty()&&!p.matches(leaving,false);
            assert !canAsk(p,last):"A video question cannot become a game question";
            assert !p.sample()&&WatchListener.reads==reads;
        }
    }
    private static void discussion()throws Exception{
        AtomicInteger calls=new AtomicInteger();
        BiliFeed feed=new BiliFeed((path,until)->{
            calls.incrementAndGet();
            if(path.equals("x/v1/dm/list.so?oid=42"))
                return "<i><chatid>42</chatid><d p=\"10.5,1,25\">她明明先看了钟</d></i>";
            if(path.endsWith("oid=237"))return "{\"code\":0,\"data\":{\"replies\":["
                    +"{\"oid\":237,\"content\":{\"message\":\"P1 00:10 她从小门走了\"}},"
                    +"{\"oid\":237,\"content\":{\"message\":\"P2 00:10 他一直握着车票\"}}]}}";
            throw new AssertionError(path);
        });
        try(WatchParty p=new WatchParty(new MainActivity(),feed)){
            p.link(player(0,2,6000,true,1),237,42,false,false);
            p.sample();
            assert job(feed)==null;
            p.audience(true);
            job(feed).get(5,TimeUnit.SECONDS);
            String scrolling="刚才飘过去的那条把我逗乐了。",below="下面这位讲得好像很懂。";
            assert !p.current.evidence(scrolling,false).contains("看了钟");
            for(int i=1;i<=5;i++){SystemClock.now+=900;p.sample();}
            assert p.current.bullet.equals("她明明先看了钟")&&p.current.comment.isEmpty();
            assert !p.current.evidence(below,false).contains("看了钟");
            // A shot can land after a timed comment, before the next
            // playback event. It must not move the controller's playhead.
            WatchMoment original=p.current;
            java.util.function.LongFunction<WatchMoment> clock=p.frameClock(original);
            WatchMoment copy=clock.apply(10999);
            assert copy.position==10999&&copy.bullet.equals(original.bullet);
            WatchMoment opening=p.opening(SystemClock.now+499);
            assert opening.position==copy.position&&opening.comment.equals(copy.comment);
            assert p.opening(SystemClock.now)==original;
            assert copy.comment.equals("他一直握着车票")&&copy.key.equals(original.key);
            assert p.current==original&&original.comment.isEmpty()&&calls.get()==2;
            assert clock.apply(120001)==null;
            SystemClock.now+=499;p.sample();
            WatchMoment visible=p.current;
            assert visible.comment.equals("他一直握着车票")&&calls.get()==2;
            assert !visible.evidence("车站叫什么？",false).contains("车票");
            assert visible.evidence("观众怎么说？",false).contains("车票");
            for(String q:new String[]{scrolling,"这句飘过来的说了啥？"}){
                String text=visible.evidence(q,false);
                assert text.contains(visible.bullet)&&!text.contains(visible.comment):text;
            }
            String text=visible.evidence(below,false);
            assert text.contains(visible.comment)&&!text.contains(visible.bullet):text;
            assert !p.cue(false).isEmpty()&&new JSONObject(p.status()).getBoolean("pulse");
            p.audience(false);
            assert !p.community()&&!p.matches(visible,true)&&!p.matches(visible,false);
            WatchMoment revoked=clock.apply(10999);
            assert revoked==null||revoked.bullet.isEmpty()&&revoked.comment.isEmpty();
            assert p.current.comment.isEmpty()&&p.current.bullet.isEmpty()&&p.cue(false).isEmpty();
            assert !p.current.evidence(scrolling,false).contains("看了钟")&&calls.get()==2;
            assert !new JSONObject(p.status()).getBoolean("pulse")&&feed.at(BV,2,10999).bullet.isEmpty();
        }
    }
    private static void late()throws Exception{
        CountDownLatch entered=new CountDownLatch(1),finished=new CountDownLatch(1);
        AtomicInteger calls=new AtomicInteger();
        BiliFeed feed=new BiliFeed((path,until)->{
            calls.incrementAndGet();entered.countDown();
            try{new CountDownLatch(1).await(3,TimeUnit.SECONDS);}catch(InterruptedException cancelled){}
            finished.countDown();
            return "<i><chatid>41</chatid><d p=\"10,1,25\">迟来的观众反应</d></i>";
        });
        try(WatchParty p=new WatchParty(new MainActivity(),feed)){
            p.link(player(77,1,10500,true,1),237,41,true,true);
            p.sample();
            Future<?> old=job(feed);
            assert entered.await(2,TimeUnit.SECONDS);
            WatchMoment live=p.current;
            p.link(player(77,1,10500,true,1),237,41,true,false);
            p.sample();
            assert old.isCancelled()&&finished.await(2,TimeUnit.SECONDS)&&calls.get()==1;
            assert !p.matches(live,false)&&p.current.bullet.isEmpty()&&!p.community();
            assert job(feed)==null&&feed.at("ep77",1,10500).bullet.isEmpty();
        }
    }
    public static void main(String[] args)throws Exception{
        snapshot();clockAndHistory();discussion();late();
        System.out.println("PASS linked playback IDs, clock, cues, CID history, timed discussion and consent withdrawal");
    }
}
