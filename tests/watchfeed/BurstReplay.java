package cn.xiaojing.duo;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Drive the feed worker and playback clock with synthetic wire data only. */
final class BurstReplay {
    private final String key, video;
    private final long duration;

    private BurstReplay(JSONObject story,long duration) {
        key=story.getString("key");
        video=story.getBoolean("series")?"ep77":"av7";
        this.duration=duration;
    }

    private String metadata(String name) {
        JSONObject part=new JSONObject().put("cid",22).put("aid",7);
        JSONObject body=new JSONObject().put("aid",7);
        boolean series=video.startsWith("ep");
        if(series) {
            part.put("id",77).put("duration",duration);
            body.put("season_title",name).put("episodes",new JSONArray().put(part));
        } else {
            part.put("page",1).put("duration",duration/1000);
            body.put("title",name).put("pages",new JSONArray().put(part));
        }
        return new JSONObject().put("code",0).put(series?"result":"data",body).toString();
    }

    private static String xml(JSONArray bullets) {
        StringBuilder out=new StringBuilder("<i><chatid>22</chatid>");
        for(int i=0;i<bullets.length();i++) {
            JSONArray row=bullets.getJSONArray(i);
            long ms=row.getLong(0);
            String text=row.getString(1).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
            out.append(String.format(Locale.ROOT,"<d p=\"%d.%03d,1,25,0,0,0,test,0\">%s</d>",
                ms/1000,ms%1000,text));
        }
        return out.append("</i>").toString();
    }

    private static String replies(JSONArray posts) {
        JSONArray messages=new JSONArray();
        for(int i=0;i<posts.length();i++) {
            JSONArray row=posts.getJSONArray(i);
            long seconds=row.getLong(0)/1000;
            String message=String.format(Locale.ROOT,"%02d:%02d %s",seconds/60,seconds%60,row.getString(1));
            messages.put(new JSONObject().put("oid",7).put("content",new JSONObject().put("message",message)));
        }
        return new JSONObject().put("code",0).put("data",new JSONObject().put("replies",messages)).toString();
    }

    private BiliFeed.Source wire(JSONObject story) {
        String data=metadata(story.getString("name"));
        String stream=xml(story.getJSONArray("bullets")),posts=replies(story.getJSONArray("comments"));
        return (path,until)->{
            if(path.equals("pgc/view/web/season?ep_id=77")||path.equals("x/web-interface/view?aid=7"))return data;
            if(path.equals("x/v1/dm/list.so?oid=22"))return stream;
            if(path.equals("x/v2/reply?type=1&sort=2&pn=1&ps=12&oid=7"))return posts;
            throw new AssertionError(path);
        };
    }

    // One independent viewing per story and speed. Labels never affect dispatch.
    private final class Delivery {
        final WatchClock clock;
        final float speed;
        final int latency;
        final boolean visual;
        private JSONObject pending;
        private int generation;
        private long last,finish;
        private final java.util.ArrayDeque<Long> history=new java.util.ArrayDeque<>();

        Delivery(WatchClock clock,float speed,int latency,boolean visual) {
            this.clock=clock;
            this.speed=speed;
            this.latency=latency;
            this.visual=visual;
        }

        void offer(JSONObject row,BiliFeed.Snapshot s,long now,String slot) {
            boolean opening=slot.endsWith("~"),peak=!opening&&s.pulse>0;
            // WatchParty.routineScan with public data enabled. A weak line
            // displayed during a visual check is still a silent frame scan.
            boolean scan=opening||!peak&&row.getInt("quality")<=15;
            row.put("source",scan?"scan":peak?"peak":"cue");
            while(!history.isEmpty()&&now-history.peekFirst()>=61000)history.removeFirst();
            long previous=history.size()>=4?history.peekFirst():0;
            long wait=ReplyTransport.waitFor(true,peak,now,last,previous,0);
            String block="";
            if(pending!=null)block="busy";
            else if(wait>0)block=wait==ReplyTransport.waitFor(true,peak,now,0,previous,0)?"rolling":"gap";
            else if(scan&&history.size()>=3)block="reserved"; // PocketAgent.canWatch
            else if(!visual&&peak&&!WatchPulse.carriesContext(s.bullet)
                    &&!WatchPulse.carriesContext(s.comment))block="noContext";
            if(!block.isEmpty()){
                row.put("outcome","blocked").put("blockedBy",block);
                return;
            }
            // Record dispatch now, independently of any subsequent silence or expiry.
            row.put("requestWall",now);
            history.addLast(now);
            last=now;
            clock.probe(now,slot);
            pending=row;
            generation=clock.generation;
            finish=now+Math.min(latency,5300); // Companion.videoTurn watchdog
            resolve(now);
        }

        void resolve(long through) {
            if(pending==null||through<finish)return;
            long pos=Math.round(finish*(double)speed);
            // Companion refreshes playback on completion, between regular polls.
            clock.update(key,finish,pos,true,speed);
            pending.put("resolvedWall",finish).put("resolvedPosition",pos);
            if(!clock.fresh(generation,last,finish))pending.put("outcome","expired");
            else if(pending.getString("source").equals("scan"))pending.put("outcome","silent");
            else {
                pending.put("outcome","opportunity").put("answerWall",finish);
                clock.take(finish,pending.getString("slot"));
            }
            pending=null;
        }
    }

    private void sample(JSONArray samples,BiliFeed feed,WatchClock clock,long now,long pos,Delivery delivery) {
        BiliFeed.Snapshot s=feed.at(video,1,pos);
        if(s.durationMs!=duration||s.bulletMs>pos||s.commentMs>pos)throw new AssertionError(key+" at "+pos);
        int quality=s.timelyCue(pos);
        String slot=delivery==null?clock.due(now,s.bulletMs,s.commentMs,false,quality,s.pulse)
            :clock.watch(now,s.bulletMs,s.commentMs,delivery.visual,quality,s.pulse);
        JSONObject row=new JSONObject().put("wall",now).put("position",pos).put("slot",slot)
            .put("bulletMs",s.bulletMs).put("bullet",s.bullet).put("commentMs",s.commentMs)
            .put("comment",s.comment).put("quality",quality).put("pulse",s.pulse);
        samples.put(row);
        if(slot.isEmpty())return;
        if(delivery!=null){
            // Companion.followVideo tries a local notice before checking the upload quota.
            if(delivery.pending==null&&clock.glance(now,slot,s.pulse,quality))
                row.put("glance",true).put("glanceWall",now);
            delivery.offer(row,s,now,slot);
        }
        else {
            // Every candidate counts as delivered, including false alarms.
            clock.probe(now,slot);
            clock.take(now,slot);
        }
    }

    private void replay(JSONObject story,int poll,int tolerance,int latency,boolean visual,boolean adaptive) throws Exception {
        JSONArray checks=story.getJSONArray("checks");
        long end=checks.getJSONObject(checks.length()-1).getLong("position");
        try(BiliFeed feed=new BiliFeed(wire(story))) {
            feed.warm(video,1);
            Field pending=BiliFeed.class.getDeclaredField("pending");
            pending.setAccessible(true);
            ((Future<?>)pending.get(feed)).get(5,TimeUnit.SECONDS);
            JSONObject result=new JSONObject().put("id",story.getString("id"));
            WatchClock manual=new WatchClock();
            manual.update(key,0,0,true,1);
            long wall=0;
            JSONArray exact=new JSONArray();
            for(int i=0;i<checks.length();i++) {
                long target=checks.getJSONObject(i).getLong("position");
                if(target<0||i>0&&target<=wall)throw new IllegalArgumentException(key+" check order");
                while(wall<target) {
                    wall=Math.min(target,wall+1000);
                    manual.update(key,wall,wall,true,1);
                }
                sample(exact,feed,manual,wall,wall,null);
            }
            result.put("checks",exact);
            for(float speed:new float[]{0.5f,1f,2f}) {
                WatchClock clock=new WatchClock();
                Delivery delivery=latency<0?null:new Delivery(clock,speed,latency,visual);
                JSONArray samples=new JSONArray();
                // Keep playback ticks alive until the last request completes.
                // Jumping straight to the reply could manufacture a seek.
                boolean polling=true;
                int interval=poll;
                for(long now=0;polling||delivery!=null&&delivery.pending!=null;now+=interval) {
                    if(delivery!=null)delivery.resolve(now);
                    long pos=Math.round(now*(double)speed);
                    clock.update(key,now,pos,true,speed);
                    if(polling){
                        sample(samples,feed,clock,now,pos,delivery);
                        if(adaptive&&delivery!=null){
                            JSONObject last=samples.getJSONObject(samples.length()-1);
                            interval=delivery.pending!=null?poll:clock.nextPoll(now,last.getLong("bulletMs"),
                                    last.getLong("commentMs"),last.getInt("quality"));
                        }
                    }
                    polling=pos<end+tolerance;
                }
                result.put(speed+"x",samples);
            }
            System.out.println(result);
        }
    }

    public static void main(String[] args) throws Exception {
        JSONArray suite=new JSONArray(Files.readString(Path.of(args[0])));
        int poll=Integer.parseInt(args[1]),tolerance=Integer.parseInt(args[2]);
        int latency=args.length>3?Integer.parseInt(args[3]):-1;
        boolean visual=args.length<5||Boolean.parseBoolean(args[4]);
        boolean adaptive=poll==WatchClock.POLL&&(args.length<6||Boolean.parseBoolean(args[5]));
        if(poll<=0||tolerance<0)throw new IllegalArgumentException("poll or tolerance");
        for(int i=0;i<suite.length();i++) {
            JSONObject story=suite.getJSONObject(i);
            JSONArray checks=story.getJSONArray("checks");
            long end=checks.getJSONObject(checks.length()-1).getLong("position");
            long tail=latency<0?0:2L*Math.min(latency,5300);
            long duration=((end+tolerance+2L*poll+tail)/1000+1)*1000;
            new BurstReplay(story,duration).replay(story,poll,tolerance,latency,visual,adaptive);
        }
    }
}
