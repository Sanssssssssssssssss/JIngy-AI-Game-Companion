package cn.xiaojing.duo;

/** Wall time limits cost. Media time gates evidence and prevents seek replays. */
final class WatchClock {
    static final int POLL=850;
    private long activeUntil,lastActivity=-1;
    private String key="";
    private long wall=-1, pos=-1, settle, next, visualAt;
    private float rate;
    private static final long AWAITING_FRAME=-2;
    private long learn=-1;
    private long earliest, probeAt, burstAt, glanceAt, scanBy;
    private final java.util.LinkedHashSet<String> noticed=new java.util.LinkedHashSet<>();
    private String lastProbe="";
    private boolean playing;
    private final java.util.LinkedHashSet<String> used=new java.util.LinkedHashSet<>();
    int generation;
    // An explicit question survives pausing and resuming the same scene.
    // A spontaneous remark needs uninterrupted playback.
    private volatile int segment;
    synchronized void disconnect(){segment=++generation;activeUntil=0;lastActivity=-1;}
    boolean sameScene(int version){return version>=segment;}

    // A long polling gap, rewinding or jumping forward invalidates queued remarks.
    synchronized boolean update(String id,long now,long ms,boolean running,float speed){
        boolean item=!id.equals(key);
        long gap=now-wall;
        long predicted=pos+(playing?Math.round(gap*(double)rate):0);
        boolean jump=item||gap<0||gap>4500||(ms<0)!=(pos<0)||ms>=0&&(ms+300<pos||Math.abs(ms-predicted)>2200);
        if(jump||playing!=running){
            activeUntil=0;lastActivity=-1;
            if(jump)disconnect();else generation++;
            settle=now+(item?4200:2500);
            visualAt=now+15000;
            scanBy=now+36000;
            if(item){
                learn=AWAITING_FRAME;
                next=Math.max(next,now+4200);
            }else if(learn>=0)learn=AWAITING_FRAME;
        }
        key=id;wall=now;pos=ms;playing=running;rate=speed;
        return jump;
    }
    private boolean burstReady(long now){
        return playing&&pos>=0&&now>=earliest&&now>=settle&&now>=burstAt&&now-wall<=2500;
    }
    // The linked player already delivered a new elapsed window between ticks.
    // At higher speeds a burst may disappear before the scheduled poll, so
    // sampling it early could spend another upload. Keep the normal timer there.
    int burstAdvance(long now,long scheduled,int priorGeneration,int previous,int pulse){
        if(priorGeneration!=generation||previous!=0||pulse<=0||!(rate>0&&rate<=1)
                ||now<wall||!burstReady(now))return 0;
        long lead=scheduled-now;
        return lead>0&&lead<=POLL?(int)lead:0;
    }
    // Poll briefly after a new line, in wall time even at double speed.
    // Re-reading the same line must not start another interval.
    int nextPoll(long now,long bullet,long comment,int quality){
        if(!burstReady(now))return POLL;
        long latest=Math.max(valid(bullet,1800),valid(comment,1800));
        if(quality>=4&&latest>lastActivity&&rate>0){
            lastActivity=latest;
            long remaining=POLL-Math.round((pos-latest)/(double)rate);
            if(remaining>0)activeUntil=Math.max(activeUntil,now+remaining);
        }
        return now<activeUntil?280:POLL;
    }
    // Audio can become ready on the player thread between two main-thread ticks.
    synchronized boolean fresh(int version,long start,long now){
        return generation==version&&playing&&now>=start&&now-start<=5200&&now-wall<3000;
    }
    // A displayed punchline can finish its first audio buffer a little later.
    // Never relax the model, subtitle, seek, pause or source freshness gates.
    synchronized boolean voice(int version,long start,long now,long shown,long cue,long at){
        if(fresh(version,start,now))return true;
        if(generation!=version||!playing||now<start||now-start>5420||now<wall||now-wall>=3000
                ||shown<start||shown-start>5200||now<shown||now-shown>1100||cue<0||cue>at||at-cue>2500
                ||rate<=0||rate>1||pos<0)return false;
        long playhead=pos+Math.round((now-wall)*(double)rate);
        return playhead>=at&&playhead-cue<=8000;
    }
    // An entry read learns the scene but never takes a speaking slot.
    // Keep it separate from ordinary clock users and manual-only mode.
    String watch(long now,long bullet,long comment,boolean visual,int quality,int pulse){
        if(learn!=-1&&(!visual||!playing||pos<0))learn=AWAITING_FRAME;
        if(learn==AWAITING_FRAME&&visual&&playing&&pos>=0&&now-wall<=2500)learn=now+1200;
        if(learn>=0&&visual&&playing&&pos>=0&&now-wall<=2500&&now>=learn&&now-learn<10000
                // A reply in the previous film only silences speech. Keep the
                // new film's first frame subject to the normal upload quota.
                &&(now<earliest||quality<=15&&pulse==0))return key+"~";
        return due(now,bullet,comment,visual,quality,pulse);
    }
    String due(long now,long bullet,long comment,boolean visual){
        return due(now,bullet,comment,visual,16);
    }
    String due(long now,long bullet,long comment,boolean visual,int quality){
        return due(now,bullet,comment,visual,quality,0);
    }
    String due(long now,long bullet,long comment,boolean visual,int quality,int pulse){
        boolean burst=pulse>0;
        if(!playing||pos<0||now<settle||now<earliest||now-wall>2500)return "";
        if(burst?now<burstAt:now<next||now<probeAt)return "";
        long stamp=Math.max(valid(bullet,5500),valid(comment,10000));
        // Length, greetings and repeated lines must not become a punchline
        // just because the player has been quiet. A visual check is independent.
        if(!burst&&quality<=15){
            // If the crowd is talking, let an actual event lead. A silent
            // picture check can otherwise occupy the upcoming laugh's slot.
            if(stamp>=0&&now<scanBy){
                if(visual&&learn==-1)visualAt=Math.max(visualAt,Math.min(scanBy,now+14000));
                return "";
            }
            // Once a frame has been offered, leave one ordinary upload
            // interval for a developing burst. Keep the first scan bounded.
            if(learn==-1&&stamp>=0&&quality>=4&&pos-stamp<=1800&&now<scanBy+14000)return "";
            stamp=-1;
        }
        if(stamp<0&&(!visual||!burst&&now<visualAt))return "";
        String slot=key+"#"+(stamp<0?pos:stamp)/15000;
        if(used.contains(slot))return "";
        String probe=burst?slot+"!":slot;
        return probe.equals(lastProbe)?"":probe;
    }
    private long valid(long at,int span){return at>=0&&at<=pos&&pos-at<=span?at:-1;}
    // Meter attempts even on silence, but reserve the long cooldown for a
    // delivered reaction. A newly arriving burst can displace a quiet scan.
    void probe(long now,String slot){
        learn=-1;
        if(slot.endsWith("~")){
            // The opening already supplied an image. Delay only routine
            // scans, leaving the first genuine audience cue eligible.
            visualAt=Math.max(visualAt,now+28000);
            scanBy=Math.max(scanBy,now+60000);
            return;
        }
        lastProbe=slot;
        probeAt=now+13500;
        burstAt=now+(slot.endsWith("!")?12000:4600);
        visualAt=now+28000;scanBy=now+60000;
    }
    // Attention is local and silent. It never marks a line as spoken,
    // consumes an upload, or replays the same glance after a seek.
    boolean glance(long now,String slot,int pulse,int quality){
        if(slot.isEmpty()||!playing||now<earliest||now<glanceAt||now-wall>2500||pulse==0&&quality<22)return false;
        String beat=slot.endsWith("!")?slot.substring(0,slot.length()-1):slot;
        if(!noticed.add(beat))return false;
        if(noticed.size()>128)noticed.remove(noticed.iterator().next());
        glanceAt=now+15000;
        return true;
    }
    void take(long now,String slot){
        used.add(slot.endsWith("!")?slot.substring(0,slot.length()-1):slot);
        if(used.size()>256)used.remove(used.iterator().next());
        earliest=now+20000;
        next=now+Math.max(20000,Math.round(38000/Math.max(1f,rate)));
        visualAt=now+85000;scanBy=visualAt+15000;
    }
    void player(long now){
        // A player question supersedes the pending silent read in this film.
        learn=-1;
        earliest=Math.max(earliest,now+24000);
        next=Math.max(next,earliest);
    }
}
