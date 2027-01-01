package cn.xiaojing.duo;

import android.os.SystemClock;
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
                assert !new WatchMemory(p.current).atPlayhead(prior.seen);
                p.link(player(0,page,60100,true,1),237,41,false,false);
                assert p.sample()&&first.key.equals(p.current.key)&&!p.matches(first,true);
                assert !canAsk(p,shown):"A to B to A cannot revive an old question";
                assert new WatchMemory(p.current).atPlayhead(prior.seen);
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
            assert p.current.bullet.isEmpty()&&p.current.comment.isEmpty();
            for(int i=1;i<=5;i++){SystemClock.now+=900;p.sample();}
            assert p.current.bullet.equals("她明明先看了钟")&&p.current.comment.isEmpty();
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
            assert visible.bullet.equals("她明明先看了钟")&&visible.bulletMs<=visible.position;
            assert visible.commentMs<=visible.position&&!visible.comment.contains("从小门");
            assert !p.cue(false).isEmpty()&&new JSONObject(p.status()).getBoolean("pulse");
            p.audience(false);
            assert !p.community()&&!p.matches(visible,true)&&!p.matches(visible,false);
            WatchMoment revoked=clock.apply(10999);
            assert revoked==null||revoked.bullet.isEmpty()&&revoked.comment.isEmpty();
            assert p.current.comment.isEmpty()&&p.current.bullet.isEmpty()&&p.cue(false).isEmpty();
            assert p.current.bullet.isEmpty()&&calls.get()==2;
            assert !new JSONObject(p.status()).getBoolean("pulse")&&feed.at(BV,2,10999).bullet.isEmpty();
        }
    }
    private static void frameClocks(){
        try(WatchParty p=new WatchParty(new MainActivity(),new BiliFeed((path,until)->""))){
            p.link(player(77,1,30000,true,1),237,41,true,false);
            p.sample();
            WatchFrames cache=new WatchFrames();
            cache.ready(SystemClock.now,5);
            int[] first=new int[80*48],second=new int[80*48];
            for(int i=0;i<first.length;i++){
                first[i]=i%3==0?150:300;
                second[i]=first[i]+300;
            }
            WatchMoment at=p.current;
            cache.retain(new byte[]{1},first,5,SystemClock.now,at);
            SystemClock.now+=380;
            p.sample();
            PageHistory.Page shared=cache.justSampled(p.current,5,SystemClock.now);
            assert shared.position==30000&&p.frameClock(p.current).apply(shared.position).position==at.position;
            assert p.current.position==30380;
            SystemClock.now+=400;
            p.link(player(77,1,30780,false,1),237,41,true,false);
            assert !p.sample()&&p.current.segment==at.segment&&p.current.generation!=at.generation;
            PageHistory before=cache.snapshot();
            assert cache.comparison(before,second,5,SystemClock.now,p.current).position==at.position;
            // Scrubbing backwards within the same part leaves the frame earlier
            // than the new playhead. Time order alone would admit it.
            p.link(player(77,1,30400,false,1),237,41,true,false);
            assert p.sample()&&p.current.segment!=at.segment;
            assert cache.comparison(before,second,5,SystemClock.now,p.current)==null;
        }
    }
    // The previous question and the next microphone opening have different
    // clocks. Refreshing the local frame cache must not retime the first one.
    private static void movingConversation(){
        BiliFeed feed=new BiliFeed((path,until)->{throw new AssertionError("Public data is off");});
        try(WatchParty p=new WatchParty(new MainActivity(),feed)){
            WatchFrames frames=new WatchFrames();
            p.link(player(77,1,12000,true,1),237,41,true,false);
            SpeechScene first=null;
            int samples=0;
            for(int tick=0;tick<=12;tick++){
                if(tick>0)SystemClock.now+=WatchClock.POLL;
                p.sample();
                if(!frames.ready(SystemClock.now,5))continue;
                frames.started(SystemClock.now);
                int[] key=new int[80*48];
                for(int i=0;i<key.length;i++)key[i]=(i+i/80)%2==0?100+tick*12:690;
                frames.retain(new byte[]{(byte)++samples},key,5,SystemClock.now,p.current);
                if(first==null)first=SpeechScene.video(frames,p.opening(SystemClock.now),5,SystemClock.now,"visit");
            }
            SpeechScene next=SpeechScene.video(frames,p.opening(SystemClock.now),5,SystemClock.now,"visit");
            assert samples>2&&first.page.image[0]==1&&first.audience.position==12000;
            assert next.page.image[0]==samples&&next.page.position==next.audience.position;
            assert next.audience.position==12000+12*WatchClock.POLL;
            p.link(player(77,1,82000,true,1),237,41,true,false);
            assert p.sample()&&!p.matches(next.audience,false);
            assert frames.openingFrame(p.current,5,SystemClock.now)==null;
        }
    }
    private static void followUps()throws Exception{
        try(WatchParty p=new WatchParty(new MainActivity(),new BiliFeed((path,until)->""))){
            WatchFrames cache=new WatchFrames();
            String line="看他把车票折成船了";
            long[] times={29950};
            String[] lines={line};
            p.link(player(77,1,30000,true,1),237,41,true,true,false,null,times,lines);
            p.sample();
            WatchMoment original=p.current;
            assert original.bullet.equals(line);
            JSONArray history=new JSONArray().put(new JSONArray().put(1).put("念一下").put("「"+line+"」").put(original.stamp()));
            cache.delivered(original,"念一下",SystemClock.now);
            int matches=0;
            for(boolean playing:new boolean[]{true,false,true}){
                SystemClock.now+=400;
                long at=p.current.position+(p.current.playing?400:0);
                p.link(player(77,1,at,playing,1),237,41,true,true,false,null,times,lines);
                assert !p.sample()&&p.matches(original,false);
                WatchMoment scene=cache.recentAudience(p.frameClock(p.current).apply(at),SystemClock.now)
                    .inViewing(cache.openedAt);
                assert scene.bullet.equals(line)&&scene.reactions.isEmpty():"live quote duplicated in history";
                JSONObject quote=WatchMemory.quotation(scene,history);
                if(quote!=null&&quote.getString("观众原文").equals("29950ms 弹幕 "+JSONObject.quote(line)))matches++;
                assert WatchMemory.quotation(scene.withoutContext(),history)==null;
            }
            assert matches==3:"attribution across play, pause and resume: "+matches+"/3";
            // Rewinding to the original second may produce identical live text.
            // Neither that text nor a later tick may re-authorize an old source.
            p.link(player(77,1,30000,true,1),237,41,true,true,false,null,times,lines);
            assert p.sample()&&!p.matches(original,false);
            assert WatchMemory.quotation(cache.recentAudience(p.current,SystemClock.now),history)==null;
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
        snapshot();clockAndHistory();discussion();frameClocks();movingConversation();followUps();late();
        System.out.println("PASS linked playback IDs, clock, cues, CID history, live mic snapshots, timed discussion and consent withdrawal");
    }
}
