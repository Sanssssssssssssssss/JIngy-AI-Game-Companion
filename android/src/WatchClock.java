package cn.xiaojing.duo;

/** Wall time limits cost. Media time gates evidence and prevents seek replays. */
final class WatchClock {
    private String key="";
    private long wall=-1, pos=-1, settle, next, visualAt;
    private float rate;
    private boolean playing;
    private final java.util.LinkedHashSet<String> used=new java.util.LinkedHashSet<>();
    int generation;
    // An explicit question survives pausing and resuming the same scene.
    // A spontaneous remark needs uninterrupted playback.
    private volatile int segment;
    void disconnect(){segment=++generation;}
    boolean sameScene(int version){return version>=segment;}

    // A long polling gap, rewinding or jumping forward invalidates queued remarks.
    boolean update(String id,long now,long ms,boolean running,float speed){
        boolean item=!id.equals(key);
        long gap=now-wall;
        long predicted=pos+(playing?Math.round(gap*(double)rate):0);
        boolean jump=item||gap<0||gap>4500||(ms<0)!=(pos<0)||ms>=0&&(ms+300<pos||Math.abs(ms-predicted)>2200);
        if(jump||playing!=running){
            if(jump)disconnect();else generation++;
            settle=now+(item?4200:2500);
            visualAt=now+15000;
            if(item)next=Math.max(next,now+4200);
        }
        key=id;wall=now;pos=ms;playing=running;rate=speed;
        return jump;
    }
    boolean fresh(int version,long start,long now){
        return generation==version&&playing&&now>=start&&now-start<=5200&&now-wall<3000;
    }
    String due(long now,long bullet,long comment,boolean visual){
        return due(now,bullet,comment,visual,16);
    }
    String due(long now,long bullet,long comment,boolean visual,int quality){
        if(!playing||pos<0||now<settle||now<next||now-wall>2500)return "";
        long stamp=Math.max(valid(bullet,5500),valid(comment,10000));
        if(stamp<0&&(!visual||now<visualAt))return "";
        if(stamp>=0){
            // Leave room for a more specific reaction after cooldown. Never queue
            // a weak line for later: every poll still needs fresh evidence.
            long elapsed=now-Math.max(settle,next);
            if(quality<=0||quality<10&&elapsed<20000||quality<=15&&elapsed<9000)return "";
        }
        String slot=key+"#"+(stamp<0?pos:stamp)/15000;
        return used.contains(slot)?"":slot;
    }
    private long valid(long at,int span){return at>=0&&at<=pos&&pos-at<=span?at:-1;}
    void take(long now,String slot){
        used.add(slot);
        if(used.size()>256)used.remove(used.iterator().next());
        next=now+38000;
        visualAt=now+85000;
    }
    void player(long now){next=Math.max(next,now+24000);}
}
