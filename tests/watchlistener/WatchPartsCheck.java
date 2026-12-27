package cn.xiaojing.duo;

import android.os.SystemClock;
import java.util.Collections;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic multipart uploads. The selected part controls both history and public reactions. */
public final class WatchPartsCheck {
    private static void player(String key){
        WatchListener.media=WatchSnapshot.player("tv.danmaku.bilibilihd","纸船合集",WatchSnapshot.fromLink(key),
                true,14000,99000,1,SystemClock.now);
    }
    private static void history() throws Exception {
        try(WatchParty p=new WatchParty(new MainActivity())){
            assert p.start("video","av237?p=1",5000,false);
            WatchMoment first=p.current;
            Backlog.Entry prior=new Backlog.Entry(1,new JSONArray().put(1).put("门口是谁？")
                    .put("讲解").put("蓝帽子邮差").put(first.stamp()));
            assert p.start("video","av237?p=2",13000,false);
            WatchMoment second=p.current;
            assert !first.key.equals(second.key);
            assert p.start("video","av237?p=02",13500,false);
            assert second.key.equals(p.current.key):"p=02 must play part two";
            assert p.current.history(Collections.singletonList(prior),false,"他是谁？").isEmpty();
            for(String invalid:new String[]{"p=0","p=","p","p=-1","p=10001","p=2a","p=2&p=1","p=1&extra=x&p=2"})
                assert !p.start("video","av237?"+invalid,14000,false):invalid;
            assert p.current.key.equals(second.key);
            player("av237");
            assert p.start("video","av237?p=2",-1,false);
            SystemClock.now+=850;
            assert !p.sample();
            assert new JSONObject(p.status()).getBoolean("linked");
            assert second.key.equals(p.current.key):"a bare player ID cannot override a selected part";
            assert p.current.history(Collections.singletonList(prior),false,"他是谁？").isEmpty();
            WatchMoment pending=p.current;
            player("av237?p=1");
            assert p.sample()&&p.current.key.equals(first.key)&&!p.matches(pending,false);
            assert !new JSONObject(p.status()).getBoolean("linked");
            assert p.current.history(Collections.singletonList(prior),false,"他是谁？").size()==1;
            player("av237");
            assert p.sample()&&!p.current.key.equals(first.key);
            assert p.current.history(Collections.singletonList(prior),false,"他是谁？").isEmpty();
            player("av237?p=2");
            assert p.start("video","av237",-1,false)&&p.current.key.equals(second.key);
        }finally{WatchListener.media=WatchSnapshot.empty(false,false);}
    }
    private static void publicContext(String link,boolean multi,int expected) throws Exception {
        AtomicInteger requests=new AtomicInteger();
        BiliFeed feed=new BiliFeed((path,until)->{
            requests.incrementAndGet();
            if(path.endsWith("aid=237"))return "{\"code\":0,\"data\":{\"aid\":237,\"pages\":["
                    +"{\"page\":1,\"cid\":41,\"duration\":90}"
                    +(multi?",{\"page\":2,\"cid\":42,\"duration\":80}":"")+"]}}";
            if(path.endsWith("oid=237"))return "{\"code\":0,\"data\":{\"replies\":[]}}";
            int cid=path.endsWith("oid=42")?42:path.endsWith("oid=41")?41:-1;
            assert cid>0:path;
            return "<i><chatid>"+cid+"</chatid><d p=\"13,1,25,0,0,0,x,1\">"
                    +(cid==42?"那顶蓝帽子":"那把红雨伞")+"</d></i>";
        });
        player("av237");
        try(WatchParty p=new WatchParty(new MainActivity(),feed)){
            assert p.start("video",link,-1,true);
            java.lang.reflect.Field job=BiliFeed.class.getDeclaredField("pending");
            job.setAccessible(true);
            ((Future<?>)job.get(feed)).get(5,TimeUnit.SECONDS);
            p.sample();
            assert requests.get()==(expected==0?1:3):requests.get();
            assert p.current.bullet.equals(expected==0?"":expected==1?"那把红雨伞":"那顶蓝帽子"):p.current.bullet;
            // An external seek may land just before the public-data toggle
            // samples the clock. Its caller still needs to drop older images.
            WatchListener.media=WatchSnapshot.player("tv.danmaku.bilibilihd","纸船合集",WatchSnapshot.fromLink("av237"),
                    true,49000,99000,1,SystemClock.now);
            assert p.audience(false)&&p.current.position==49000;
            assert p.current.bullet.isEmpty();
        }finally{WatchListener.media=WatchSnapshot.empty(false,false);}
    }
    public static void main(String[] args)throws Exception{
        String uri="https://www.bilibili.com/video/av237?tracking=drop";
        assert WatchSnapshot.fromMetadata(uri,"av237?p=02").url.equals("https://www.bilibili.com/video/av237?p=2");
        assert WatchSnapshot.fromMetadata(uri,"av238?p=2").mediaId.equals("av237");
        assert WatchSnapshot.fromMetadata(uri+"&p=1","av237?p=2").page==1;
        history();
        publicContext("av237?p=02",true,2);
        publicContext("av237?p=1",true,1);
        publicContext("",true,0);
        publicContext("",false,1);
        System.out.println("PASS selected and unknown parts, history, timed reactions and seek during revocation");
    }
}
