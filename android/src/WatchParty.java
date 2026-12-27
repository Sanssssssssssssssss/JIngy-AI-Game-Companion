package cn.xiaojing.duo;

import android.os.SystemClock;
import org.json.JSONObject;

/** Main-thread subscription. No capture, account or network use until opt-in. */
final class WatchParty implements AutoCloseable {
    final WatchClock clock=new WatchClock();
    private final BiliFeed feed=new BiliFeed();
    private final MainActivity host;
    private WatchSnapshot selected;
    private boolean enabled,community,manual,running;
    private String unknown;
    private String mode="", bound="", last="";
    private long start,base,bullet=-1,comment=-1;
    volatile WatchMoment current;
    WatchParty(MainActivity host){this.host=host;}
    boolean on(){return enabled;}
    boolean start(String kind,String link,long position,boolean publicData){
        if(!"auto".equals(kind)&&!"series".equals(kind)&&!"video".equals(kind))return false;
        WatchSnapshot parsed=WatchSnapshot.fromLink(link);
        if(!link.isEmpty()&&parsed.mediaId.isEmpty())return false;
        if(position < -1 || position>359999000 || position>=0&&parsed.mediaId.isEmpty())return false;
        reset();
        unknown=java.util.UUID.randomUUID().toString();
        mode=kind;selected=parsed;community=publicData;enabled=true;
        base=position;manual=position>=0;running=manual;start=SystemClock.elapsedRealtime();
        sample();
        return true;
    }
    void reset(){
        enabled=false;current=null;bound=last="";clock.disconnect();
        WatchListener.stop();feed.clear();
    }
    @Override public void close(){reset();feed.close();}
    void toggle(){
        if(!manual||!enabled)return;
        long now=SystemClock.elapsedRealtime();
        if(running)base+=now-start;
        running=!running;start=now;
        sample();
    }
    String status(){
        WatchMoment m=current;
        if(m==null)return "";
        return "{\"group\":"+JSONObject.quote(m.title)+",\"name\":"+JSONObject.quote(m.name)
            +",\"ms\":"+m.position+",\"playing\":"+m.playing+",\"manual\":"+manual
            +",\"publicData\":"+community+",\"linked\":"+(!selected.mediaId.isEmpty())
            +",\"pulse\":"+(!m.bullet.isEmpty()||!m.comment.isEmpty())+"}";
    }
    boolean sample(){
        if(!enabled)return false;
        long now=SystemClock.elapsedRealtime();
        WatchSnapshot media=manual?WatchSnapshot.empty(false,false):WatchListener.read(host);
        String source=media.pkg+"/"+media.title;
        if(!manual&&!selected.mediaId.isEmpty()&&media.active){
            if(bound.isEmpty())bound=source;
            if(!source.equals(bound)||!media.mediaId.isEmpty()&&(!selected.mediaId.equals(media.mediaId)||selected.page!=media.page)){
                selected=WatchSnapshot.empty(false,false);bound="";
            }
        }
        String id=selected.mediaId.isEmpty()?media.mediaId:selected.mediaId;
        int page=selected.mediaId.isEmpty()?media.page:selected.page;
        boolean series=mode.equals("series")||mode.equals("auto")&&id.startsWith("ep");
        boolean playing=manual?running:media.playing;
        long ms=manual?base+(running?now-start:0):media.positionMs;
        if(community&&!id.isEmpty())feed.warm(id,page);
        BiliFeed.Snapshot data=feed.at(community?id:"",page,ms);
        if(manual&&data.durationMs>0&&ms>=data.durationMs){base=ms=data.durationMs;running=playing=false;}
        String name=media.title.isEmpty()?data.title:media.title;
        if(name.isEmpty())name=id;
        String item=id.isEmpty()?source:id+"/"+page;
        if(id.isEmpty()&&media.title.isEmpty()){item=unknown;ms=-1;playing=false;}
        boolean jumped=clock.update(item,now,ms,playing,manual?1:media.speed);
        current=new WatchMoment(series,name,item,ms,playing,clock.generation,data.bullet,data.comment);
        bullet=data.bulletMs;comment=data.commentMs;
        return jumped;
    }
    String cue(boolean visual){return clock.due(SystemClock.elapsedRealtime(),bullet,comment,visual);}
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
