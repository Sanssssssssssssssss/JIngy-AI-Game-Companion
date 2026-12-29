package cn.xiaojing.duo;

import android.os.SystemClock;
import org.json.JSONObject;

/** Main-thread subscription. No capture, account or network use until opt-in. */
final class WatchParty implements AutoCloseable {
    final WatchClock clock=new WatchClock();
    private final BiliFeed feed;
    private final MainActivity host;
    private WatchSnapshot selected,observed;
    private volatile WatchSnapshot duo;
    private boolean estimated;
    private long aid,cid;
    boolean linked(){return duo!=null&&cid>0;}
    void link(WatchSnapshot player,long aid,long cid,boolean series,boolean publicData){
        link(player,aid,cid,series,publicData,false,null,null,null);
    }
    void link(WatchSnapshot player,long aid,long cid,boolean series,boolean publicData,boolean single,
              String[] info,long[] times,String[] lines){
        if(!linked())startDuo(series?"series":"video",player);
        if(community&&!publicData){clock.disconnect();feed.clear();}
        mode=series?"series":"video";
        duo=player;this.aid=aid;this.cid=cid;community=publicData;
        if(publicData&&aid>0)feed.playerWindow(player.mediaId,player.page,aid,cid,player.positionMs,
                !series&&single,info,times,lines);
    }
    boolean duo(){return duo!=null;}
    void startDuo(String kind,WatchSnapshot player){
        reset();
        mode=kind;selected=WatchSnapshot.empty(false,false);
        community=manual=running=estimated=false;
        enabled=true;duo=player;percent=100;
        sample();
    }
    void controls(WatchSnapshot player){
        if(!duo())return;
        estimated=player==null&&duo.playing;
        if(player==null)return;
        // A whole-second readout can lag the running clock by nearly a
        // second. Avoid manufacturing a backward seek on each poll.
        WatchSnapshot predicted=duo.at(SystemClock.elapsedRealtime());
        if(player.title.equals(predicted.title)&&player.durationMs==predicted.durationMs&&
                predicted.playing&&player.playing&&predicted.speed==player.speed&&
                predicted.positionMs>=player.positionMs&&predicted.positionMs-player.positionMs<1000)return;
        duo=player;
    }
    private boolean enabled,community,manual,running,changedSource;
    private String unknown;
    private String mode="", bound="", last="";
    private int percent=100,cueQuality;
    private String mediaId="",mediaItem="";
    private int mediaPage;
    private long start,base,bullet=-1,comment=-1;
    volatile WatchMoment current;
    WatchParty(MainActivity host){this(host,new BiliFeed());}
    WatchParty(MainActivity host,BiliFeed feed){this.host=host;this.feed=feed;}
    boolean on(){return enabled;}
    boolean community(){return community;}
    boolean sourceChanged(){return changedSource;}
    boolean start(String kind,String link,long position,boolean publicData){
        if(!"auto".equals(kind)&&!"series".equals(kind)&&!"video".equals(kind))return false;
        WatchSnapshot parsed=WatchSnapshot.fromLink(link);
        if(!link.isEmpty()&&parsed.mediaId.isEmpty())return false;
        if(position < -1 || position>359999000 || position>=0&&parsed.mediaId.isEmpty())return false;
        reset();
        mode=kind;selected=parsed;community=publicData;enabled=true;
        percent=100;base=position;manual=position>=0;running=manual;start=SystemClock.elapsedRealtime();
        sample();
        return true;
    }
    void reset(){
        duo=null;aid=cid=0;estimated=false;enabled=changedSource=false;current=null;observed=null;unknown=null;bound=last="";clock.disconnect();
        WatchListener.stop();feed.clear();
    }
    @Override public void close(){reset();feed.close();}
    private long at(long now){
        return Math.min(359999000L,base+(running?Math.round(Math.max(0,now-start)*(percent/100d)):0));
    }
    boolean align(String kind,int position,boolean publicData){
        if(!manual||!enabled||position<0||position>359999000||
           !("auto".equals(kind)||"series".equals(kind)||"video".equals(kind)))return false;
        mode=kind;
        if(community&&!publicData)feed.clear();
        community=publicData;
        return calibrate(position);
    }
    boolean shift(int seconds){
        if(!manual||!enabled||(seconds!=-5&&seconds!=5))return false;
        return calibrate(Math.max(0,Math.min(359999000L,at(SystemClock.elapsedRealtime())+seconds*1000L)));
    }
    boolean calibrate(long position){
        if(!manual||!enabled||position<0||position>359999000L)return false;
        start=SystemClock.elapsedRealtime();base=position;
        clock.disconnect();
        sample();
        return true;
    }
    boolean speed(int value){
        if(!manual||!enabled||!(value==50||value==75||value==100||value==125||value==150||value==200))return false;
        long now=SystemClock.elapsedRealtime();
        base=at(now);start=now;percent=value;
        return sample();
    }
    void hideSubtitles(){
        feed.forgetCaption();
        if(enabled)sample();
    }
    boolean audience(boolean allow){
        if(!enabled||community==allow)return false;
        community=allow;
        if(!community){clock.disconnect();feed.clear();}
        return sample();
    }
    boolean toggle(){
        if(!manual||!enabled)return false;
        long now=SystemClock.elapsedRealtime();
        base=at(now);
        running=!running;start=now;
        return sample();
    }
    String status(){
        WatchMoment m=current;
        if(m==null)return "";
        return "{\"group\":"+JSONObject.quote(m.title)+",\"name\":"+JSONObject.quote(m.name)
            +",\"item\":"+JSONObject.quote(m.key)+",\"generation\":"+m.generation
            +",\"internal\":"+linked()+",\"duo\":"+duo()+",\"estimated\":"+estimated
            +",\"shelf\":"+JSONObject.quote(mode)+",\"ms\":"+m.position+",\"playing\":"+m.playing+",\"manual\":"+manual+",\"rate\":"+percent
            +",\"publicData\":"+community+",\"linked\":"+(linked()||!selected.mediaId.isEmpty())
            +",\"pulse\":"+(!m.bullet.isEmpty()||!m.comment.isEmpty())+"}";
    }
    boolean sample(){
        changedSource=false;
        if(!enabled)return false;
        long now=SystemClock.elapsedRealtime();
        WatchSnapshot media=duo!=null?duo.at(now):manual?WatchSnapshot.empty(false,false):WatchListener.read(host);
        changedSource=!manual&&observed!=null&&!media.sameSource(observed);
        observed=media;
        String source=media.pkg+"/"+media.title+(duo!=null?"/"+media.durationMs:"");
        if(changedSource&&!bound.isEmpty()){
            selected=WatchSnapshot.empty(false,false);bound="";
        }
        if(!manual&&!selected.mediaId.isEmpty()&&media.active){
            if(bound.isEmpty())bound=source;
            // Some controllers announce only the upload ID even when the
            // viewer explicitly supplied P2. A different, known part wins.
            if(!source.equals(bound)||!media.mediaId.isEmpty()&&(!selected.mediaId.equals(media.mediaId)
                    ||media.page>0&&selected.page!=media.page)){
                selected=WatchSnapshot.empty(false,false);bound="";
            }
        }
        String id=selected.mediaId.isEmpty()?media.mediaId:selected.mediaId;
        int page=selected.mediaId.isEmpty()?media.page:selected.page;
        boolean series=mode.equals("series")||mode.equals("auto")&&id.startsWith("ep");
        boolean playing=manual?running:media.playing;
        long ms=manual?at(now):media.positionMs;
        if(community&&!id.isEmpty()){
            if(linked()&&aid>0)feed.warmPlayer(id,page,aid,cid);
            else if(page==0)feed.warmSingle(id);else feed.warm(id,page);
        }
        BiliFeed.Snapshot data=community&&linked()&&aid>0?feed.atPlayer(id,page,aid,cid,ms,""):
            feed.at(community?id:"",page,ms,"");
        if(manual&&data.durationMs>0&&ms>=data.durationMs){base=ms=data.durationMs;running=playing=false;}
        String name=media.title.isEmpty()?data.title:media.title;
        if(name.isEmpty())name=id;
        // Keep the existing bare-ID history key. New explicit P1 entries
        // must not inherit observations from an unspecified part.
        String item=id.isEmpty()?source:id+"/"+(page==0?"1":page==1&&!id.startsWith("ep")?"p1":page);
        if(linked())item=id+"/cid"+cid;
        if(id.isEmpty()&&media.title.isEmpty()){
            // An unidentified stretch ends when a player is recognized or replaced.
            if(unknown==null||changedSource)unknown=java.util.UUID.randomUUID().toString();
            item=unknown;ms=-1;playing=false;
        }else unknown=null;
        // A different controller may be playing exactly the same video at the same
        // second. Reuse its content history but invalidate the pending delivery.
        boolean jumped=clock.update(PlaySessions.watchKey(item),now,ms,playing,manual?percent/100f:media.speed);
        if(changedSource&&!jumped)clock.disconnect();
        mediaId=id;mediaPage=page;mediaItem=item;
        current=new WatchMoment(series,name,item,ms,playing,clock.generation,data);
        bullet=data.bulletMs;comment=data.commentMs;cueQuality=data.timelyCue(ms);
        return jumped||changedSource;
    }
    // Freeze the approved source on the main thread. The worker may
    // read the existing public cache but cannot warm a new feed or move
    // playback. In particular it must not borrow the next episode's CID.
    java.util.function.LongFunction<WatchMoment> frameClock(WatchMoment sample){
        if(!linked())return ms->null;
        return lookup(sample,"");
    }
    // Capture the media identity before dispatch. Ranking happens on the
    // worker at the original playhead, never the time the transcript arrives.
    java.util.function.LongFunction<WatchMoment> lookup(WatchMoment sample,String query){
        String item=mediaItem,id=community?mediaId:"";
        int page=mediaPage;
        long video=aid,part=cid,duration=duo==null?-1:duo.durationMs;
        if(!sample.key.equals(PlaySessions.watchKey(item)))return ms->null;
        return ms->{
            if(ms<0||duration>0&&ms>duration||!clock.sameScene(sample.generation))return null;
            BiliFeed.Snapshot at=part>0&&video>0?feed.atPlayer(id,page,video,part,ms,query):feed.at(id,page,ms,query);
            return new WatchMoment(WatchMoment.SERIES.equals(sample.title),sample.name,item,ms,
                    sample.playing,sample.generation,at);
        };
    }
    // A new frame can predate the next player tick. Read the same
    // player's clock at mic down without advancing the subscription or
    // relaxing the no-rewind check on the saved frame.
    WatchMoment opening(long now){
        WatchMoment live=current;
        if(live==null||!linked()||!live.playing)return live;
        long ms=duo.at(now).positionMs;
        if(ms<=live.position||live.position<0)return live;
        WatchMoment projected=frameClock(live).apply(ms);
        return projected==null?live:projected;
    }
    boolean glance(String slot){
        return current!=null&&clock.glance(SystemClock.elapsedRealtime(),slot,current.pulse,cueQuality);
    }
    int nextPoll(){
        return current!=null&&community?clock.nextPoll(SystemClock.elapsedRealtime(),bullet,comment,cueQuality)
                :WatchClock.POLL;
    }
    boolean routineScan(){
        return community&&current!=null&&current.pulse==0&&cueQuality<=15;
    }
    String cue(boolean visual){
        return current==null?"":clock.watch(SystemClock.elapsedRealtime(),bullet,comment,visual,cueQuality,current.pulse);
    }
    // The UI can still show the previous episode after a player callback.
    // A pause advances generation without leaving the scene.
    boolean acceptsQuestion(String title,String item,int generation){
        WatchMoment m=current;
        return m!=null&&m.title.equals(title)&&m.key.equals(item)
            &&generation<=m.generation&&clock.sameScene(generation);
    }
    boolean matches(WatchMoment clip,boolean aside){
        WatchMoment m=current;
        if(m==null||!m.key.equals(clip.key)||!m.title.equals(clip.title))return false;
        if(aside)return m.generation==clip.generation&&m.playing;
        return clock.sameScene(clip.generation)&&(m.position<0&&clip.position<0||
            m.position>=0&&clip.position>=0&&m.position+900>=clip.position);
    }
    boolean accepts(WatchMoment clip,boolean aside,long start){
        return matches(clip,aside)&&(!aside||clock.fresh(clip.generation,start,SystemClock.elapsedRealtime()));
    }
    void notifyPage(){
        String json=status();
        if(!json.isEmpty()&&!last.equals(json)){
            last=json;
            host.js("window.whaleReceive?.({type:'media',state:"+json+"})");
        }
    }
}
