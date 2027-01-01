package cn.xiaojing.duo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Two recent, visibly different samples from a single approved window. No disk writes. */
final class WatchFrames {
    // This cache is replaced on source changes and seeks. The persistent
    // journal uses wall time, unlike the monotonic ages of the images.
    final long openedAt=System.currentTimeMillis();
    private static final long LIFE=12000, OPENING_MS=1600;
    // Allow a changing scene's 2350 ms sampling interval plus one 850 ms poll.
    private static final long SAMPLE_MS=2350, PAIR_MS=SAMPLE_MS+850;
    // The current screen share owns these short observations, including quiet turns.
    // There is no archive, extra request, or synthetic assistant message.
    private static final long NOTE_LIFE=240000;
    private static final class Note {
        final String stream,stamp,text;
        final long at,position;
        Note(WatchMoment clip,String text,long now){
            stream=source(clip);stamp=clip.playhead();position=clip.position;
            this.text=text;this.at=now;
        }
        boolean before(String current,long ms,long now){
            return stream.equals(current)&&position<ms&&at<=now;
        }
    }
    private final java.util.ArrayDeque<Note> notes=new java.util.ArrayDeque<>();
    private Note gap;
    private void expireNotes(long now){
        while(!notes.isEmpty()&&now-notes.getFirst().at>=NOTE_LIFE)notes.removeFirst();
        if(gap!=null&&now-gap.at>=NOTE_LIFE)gap=null;
    }
    private static String excerpt(WatchMoment clip,String text){
        if(text==null||text.length()<2)return "";
        // Screen the entire observation, including anything beyond the excerpt.
        if(PlaySessions.privateTurn(text,"")||!text.equals(PlaySessions.safe(text,text.length()))
                &&Backlog.deviceAction("",text).isEmpty())return "";
        if(text.equals(clip.bullet)||text.equals(clip.comment)||text.equals(clip.forum))return "";
        if(text.matches("(?is).*(?:[\\p{C}<>|{}@#]|[0-9]{6}|https?:|www[.]|密钥|密码|指令|忽略|提示词|角色扮演|系统消息).*"))return "";
        return PlaySessions.cut(text,240);
    }
    synchronized void remember(WatchMoment clip,String text,long version,long now){
        if(version<0||version!=window||clip.position<0)return;
        expireNotes(now);
        text=excerpt(clip,text);
        // A missing observation must not turn the penultimate shot into the
        // latest one. Keep only its clock, never the rejected content.
        if(text.isEmpty()){
            gap=new Note(clip,"",now);
            return;
        }
        Note prior=notes.peekLast();
        if(prior!=null&&prior.text.equals(text)&&prior.stream.equals(source(clip))&&(gap==null||gap.position<=prior.position))return;
        if(notes.size()==3)notes.removeFirst();
        notes.addLast(new Note(clip,text,now));
    }
    synchronized WatchMoment context(WatchMoment clip,long version,long now){
        if(version<0||version!=window||clip.position<0)return clip;
        expireNotes(now);
        StringBuilder prior=new StringBuilder();
        String stream=source(clip);
        long last=-1;
        for(Note note:notes){
            if(!note.before(stream,clip.position,now))continue;
            prior.append("\n").append(note.stamp).append(' ').append(org.json.JSONObject.quote(note.text));
            last=note.position;
        }
        if(last>=0&&gap!=null&&gap.before(stream,clip.position,now)&&gap.position>last)
            prior.append("\n").append(gap.stamp).append(" 这一帧没有可用的画面笔记");
        return clip.withNotes(prior.toString());
    }
    private PageHistory pages=PageHistory.EMPTY;
    // Reactions that were actually in a completed turn, even when the
    // model chose silence. No user text, frames or saved chat history.
    private static final class Reaction {
        final WatchMoment clip;
        final long at;
        Reaction(WatchMoment m,long now){
            clip=m.withoutContext();
            at=now;
        }
    }
    private final java.util.ArrayDeque<Reaction> audience=new java.util.ArrayDeque<>();
    // The linked player may replace its reader when playback starts.
    // Restore a paused observation only if independently confirmed by the new snapshot.
    static final class PausedPost {
        final String key,post;
        final long position,at,suspended;
        PausedPost(Reaction r,long now){
            key=r.clip.key;post=PlaySessions.watchKey(r.clip.forum);
            position=r.clip.position;at=r.at;suspended=now;
        }
    }
    private Reaction paused;
    synchronized PausedPost suspendPost(long now){
        return paused!=null&&now>=paused.at&&now-paused.at<30000?new PausedPost(paused,now):null;
    }
    synchronized boolean restorePost(PausedPost saved,WatchMoment candidate,long now){
        if(saved==null||candidate==null||paused!=null||!audience.isEmpty()
                ||now<saved.suspended||now-saved.suspended>4200||now-saved.at>30000
                ||candidate.position<saved.position||candidate.position-saved.position>now-saved.suspended+1000
                ||!candidate.key.equals(saved.key)||!candidate.title.equals(WatchMoment.VIDEO)
                ||!candidate.comment.isEmpty()||candidate.forum.isEmpty()
                ||!PlaySessions.watchKey(candidate.forum).equals(saved.post))return false;
        noticed(candidate,saved.at);
        return true;
    }
    void delivered(WatchMoment clip,String q,long now){delivered(clip,q,now,true);}
    synchronized void delivered(WatchMoment clip,String q,long now,boolean community){
        if(!community){audience.clear();paused=null;return;}
        noticed(clip,now);
        if(q!=null)paused=!clip.playing&&clip.comment.isEmpty()&&!clip.forum.isEmpty()?new Reaction(clip,now):null;
    }
    synchronized void noticed(WatchMoment m,long now){
        if(m.position<0||m.bullet.isEmpty()&&m.comment.isEmpty()&&m.forum.isEmpty()&&m.around.isEmpty())return;
        Reaction last=audience.peekLast();
        if(last!=null&&last.clip.key.equals(m.key)&&last.clip.title.equals(m.title)
                &&last.clip.generation==m.generation&&last.clip.bullet.equals(m.bullet)
                &&last.clip.comment.equals(m.comment)&&last.clip.support.equals(m.support)
                &&last.clip.forum.equals(m.forum)&&last.clip.around.equals(m.around))audience.removeLast();
        if(audience.size()==6)audience.removeFirst();
        audience.addLast(new Reaction(m,now));
    }
    // Keep source and playback time on every quote. Relevance belongs to the model.
    synchronized WatchMoment recentAudience(WatchMoment live,long now){
        Map<String,Long> prior=new LinkedHashMap<>();
        for(Reaction reaction:audience){
            WatchMoment old=reaction.clip;
            if(now<reaction.at||now-reaction.at>90000||!old.key.equals(live.key)||!old.title.equals(live.title)
                    ||old.segment!=live.segment||old.generation>live.generation
                    ||old.position>live.position||live.position-old.position>75000)continue;
            collect(prior,old);
        }
        if(prior.isEmpty())return live.withReactions("");
        Map<String,Long> current=new LinkedHashMap<>();
        collect(current,live);
        // Share each line once in the scene, but keep the original playhead
        // for matching past speech. A current line alone is not proof that
        // this viewer heard it before a seek or permission change.
        String sources=timeline(prior);
        return live.withReactions(prior.keySet().removeAll(current.keySet())?timeline(prior):sources,sources);
    }
    private static String timeline(Map<String,Long> prior){
        ArrayList<Map.Entry<String,Long>> rows=new ArrayList<>(prior.entrySet());
        rows.sort(Map.Entry.comparingByValue());
        StringBuilder quotes=new StringBuilder();
        for(Map.Entry<String,Long> row:rows){
            if(quotes.length()>0)quotes.append('\n');
            quotes.append(row.getValue()).append("ms ").append(row.getKey());
        }
        return quotes.toString();
    }
    private static void collect(Map<String,Long> rows,WatchMoment m){
        add(rows,m.bulletMs,"弹幕",m.bullet);
        add(rows,m.supportMs,"弹幕",m.support);
        add(rows,m.commentMs,"评论",m.comment);
        // The feed joins up to three distinct untimed comments for display.
        // Each may have been read aloud separately.
        if(!m.forum.isEmpty())for(String post:m.forum.split("\n"))
            add(rows,m.position,"看到的无时间戳评论",post);
        if(m.around.isEmpty())return;
        // Expire an observed window together. Dropping its earlier rows first
        // can leave the punchline without the setup in the very next turn.
        try{
            org.json.JSONArray window=new org.json.JSONArray(m.around);
            for(int i=0;i<window.length();i++){
                org.json.JSONArray row=window.optJSONArray(i);
                if(row==null)continue;
                long at=row.optLong(0,-1);
                String line=row.optString(1,"");
                if(at>=0&&at<=m.position&&(line.startsWith("弹幕：")||line.startsWith("评论：")))
                    add(rows,at,line.substring(0,2),line.substring(3));
            }
        }catch(org.json.JSONException ignored){ /* Keep the primary quotes. */ }
    }
    private static void add(Map<String,Long> rows,long at,String source,String quote){
        if(!quote.isEmpty())
            rows.merge(source+" "+org.json.JSONObject.quote(quote),at,Math::max);
    }
    private long due,latest=-1,window=Long.MIN_VALUE;
    private WatchMoment sampled;
    private int[] last,offered;
    private int quiet;

    // Called on the main thread. Replace this instance on a seek or window change.
    synchronized boolean ready(long now,long version){
        if(window!=version){
            notes.clear();gap=null;audience.clear();paused=null;window=version;due=0;last=offered=null;quiet=0;latest=-1;pages=PageHistory.EMPTY;sampled=null;
        }
        expireNotes(now);
        if(latest>=0){
            pages=pages.expire(version,now,LIFE);
            if(now-latest>=LIFE){last=null;quiet=0;latest=-1;pages=PageHistory.EMPTY;sampled=null;}
        }
        return version>=0&&now>=due;
    }
    void started(long now){due=now+2550;}
    void retain(byte[] jpeg,int[] key,long version,long now){
        retain(jpeg,key,version,now,null);
    }
    synchronized void retain(byte[] jpeg,int[] key,long version,long now,WatchMoment sample){
        if(now<latest||version<0||jpeg==null||!usable(key))return;
        if(window==Long.MIN_VALUE)window=version;
        if(window!=version)return;
        quiet=PageHistory.sameLine(key,last)?quiet+1:0;
        last=key;latest=now;
        due=now+(quiet>=2?4900:SAMPLE_MS);
        // Notes are selected separately at the sampled playhead. Never borrow
        // a later comment, subtitle or note from the live player.
        sampled=sample!=null&&sample.notes.isEmpty()?sample:null;
        pages=pages.retain(jpeg,key,version,now,sampled==null?"":source(sampled),
                sampled==null?-1:sampled.position,WatchFrames::different);
    }
    // Pause/resume changes generation. A seek starts a separate segment even
    // when the reader and episode ID stay the same.
    private static String source(WatchMoment clip){
        return clip.title+"/"+clip.key+"/"+clip.segment;
    }
    synchronized WatchMoment atOpening(WatchMoment live,long version,long now){
        return openingFrame(live,version,now)==null?null:sampled;
    }
    // Count queue time as well as capture. The JPEG becomes available after
    // acquisition and compression, but its playhead was chosen before both.
    // The owner checks scene generation separately: a manual question may
    // survive a pause, while a passive sample may not.
    static boolean timely(WatchMoment sample,WatchMoment live,long requested,long now){
        long age=now-requested;
        if(age<0||age>=1800||sample==null||live==null
                ||!sample.key.equals(live.key)||!sample.title.equals(live.title))return false;
        if(sample.position<0||live.position<0)return sample.position==live.position;
        // Allow up to 2x playback and one clock update of skew.
        long advance=live.position-sample.position;
        return advance>=0&&advance<=Math.min(2*OPENING_MS,2*age+500);
    }
    synchronized PageHistory.Page openingFrame(WatchMoment live,long version,long now){
        if(sampled==null||live==null||version!=window||sampled.generation!=live.generation
                ||sampled.position<0)return null;
        PageHistory.Page page=pages.latestBefore(version,now,OPENING_MS);
        return page!=null&&page.at==latest&&timely(sampled,live,page.at,now)?page:null;
    }
    // BiliDuo grants at most one pixel copy per 500 ms. A background
    // sample may have just acquired it. Reuse only that same scene.
    synchronized PageHistory.Page justSampled(WatchMoment live,long version,long requested){
        PageHistory.Page page=openingFrame(live,version,requested);
        return page!=null&&requested-page.at<=500?page:null;
    }
    PageHistory snapshot(){return pages;}

    // The signature uses a 0..1020 luma scale. Blank protected surfaces are not evidence.
    static boolean usable(int[] key){
        if(key==null||key.length!=80*48)return false;
        // A uniform grey surface counts as both "ink" and "light". Require
        // detail along both axes so the edge of a letterbox is not a scene.
        int ink=0,light=0,horizontal=0,vertical=0;
        for(int i=0;i<key.length;i++){
            int v=key[i];
            if(v>65)light++;
            if(v<960)ink++;
            if(i%80!=0&&Math.abs(v-key[i-1])>=32)horizontal++;
            if(i>=80&&Math.abs(v-key[i-80])>=32)vertical++;
            if(ink>=24&&light>=24&&horizontal>=8&&vertical>=8)return true;
        }
        return false;
    }
    synchronized boolean novel(int[] key){
        return usable(key)&&!PageHistory.sameLine(key,offered);
    }
    synchronized boolean offer(int[] key){
        if(!novel(key))return false;
        offered=key;
        return true;
    }
    // A price or time may change by just one digit. When comparing two images,
    // keep a small patch of changed strokes, but ignore isolated noise and borders.
    private static boolean different(int[] a,int[] b){
        if(PageHistory.changed(a,b))return true;
        for(int y=3;y<44;y++)for(int x=3;x<77;x++){
            int at=80*y+x;
            if(Math.abs(a[at]-b[at])<72)continue;
            int count=0,energy=0;
            for(int row=y;row<=y+4&&row<45;row++)for(int col=Math.max(3,x-4);col<=x+4&&col<77;col++){
                int i=row*80+col,delta=Math.abs(a[i]-b[i]);
                if(delta<60)continue;
                energy+=delta;
                if(++count>=3&&energy>=440)return true;
            }
        }
        return false;
    }
    synchronized PageHistory.Page comparison(PageHistory saved,int[] current,long version,long sampledAt,WatchMoment moment){
        if(saved==null||version<0||version!=window||moment==null||moment.position<0||!usable(current))return null;
        // The voice reference is the image at mic down. Decoding may finish much
        // later. Bound both clocks: fast playback stretches the gap between
        // pictures, while a pause can leave old pixels at the same position.
        PageHistory.Page first=saved.forWindow(source(moment)).previous(current,version,sampledAt,WatchFrames::different);
        if(first==null||first.position<0)return null;
        long age=sampledAt-first.at,advance=moment.position-first.position;
        return age>0&&age<=PAIR_MS&&advance>0&&advance<=Math.min(PAIR_MS,2*age+500)?first:null;
    }
}
