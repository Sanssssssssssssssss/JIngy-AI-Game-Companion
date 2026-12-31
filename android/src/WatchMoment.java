package cn.xiaojing.duo;

import java.util.Locale;

/** Immutable evidence at one playhead. Public reactions are never a transcript. */
final class WatchMoment {
    static final String SERIES="一起追番", VIDEO="一起看视频";
    final String title, name, key, bullet, comment, notes, reactions, support, card, forum, chorus, around;
    // Local attribution still needs sources that also appear in the live window.
    final String priorQuotes;
    final long position,bulletMs,commentMs,supportMs;
    // Only delivered chat from this viewing is live evidence.
    // The journal uses wall time. Never compare this to the playback clock.
    final long deliveredFrom;
    final int pulse;
    // A pause invalidates pending speech but keeps the same playback segment.
    final int generation,segment;
    final boolean playing;
    WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,String bullet,String comment){
        this(series,name,item,ms,playing,generation,bullet,comment,ms,ms,0);
    }
    WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,BiliFeed.Snapshot data){
        this(series,name,item,ms,playing,generation,generation,data);
    }
    WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,int segment,BiliFeed.Snapshot data){
        this(series,name,item,ms,playing,generation,segment,data.bullet,data.comment,data.bulletMs,data.commentMs,data.pulse,data.support,data.supportMs,data.card,data.forum,data.chorus,data.around);
    }
    WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,
            String bullet,String comment,long dmAt,long postAt,int pulse){
        this(series,name,item,ms,playing,generation,bullet,comment,dmAt,postAt,pulse,"",-1);
    }
    WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,
            String bullet,String comment,long dmAt,long postAt,int pulse,String support,long supportMs){
        this(series,name,item,ms,playing,generation,bullet,comment,dmAt,postAt,pulse,support,supportMs,"","","");
    }
    WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,
            String bullet,String comment,long dmAt,long postAt,int pulse,String support,long supportMs,
            String context,String forum,String chorus){
        this(series,name,item,ms,playing,generation,generation,bullet,comment,dmAt,postAt,pulse,support,supportMs,
                context,forum,chorus,"");
    }
    private WatchMoment(boolean series,String name,String item,long ms,boolean playing,int generation,int segment,
            String bullet,String comment,long dmAt,long postAt,int pulse,String support,long supportMs,
            String context,String forum,String chorus,String around){
        deliveredFrom=0;
        this.around=ms<0?"":around;
        this.chorus=ms<0?"":chorus;
        this.forum=series||ms<0?"":forum;
        notes="";reactions=priorQuotes="";card=context;
        this.bullet=dmAt>=0&&dmAt<=ms?PlaySessions.safe(bullet,60):"";
        this.comment=postAt>=0&&postAt<=ms?PlaySessions.safe(comment,72):"";
        this.supportMs=supportMs;
        this.support=ms>=supportMs&&supportMs>=0&&!this.bullet.isEmpty()?BiliFeed.clean(support,48):"";
        bulletMs=dmAt;commentMs=postAt;this.pulse=pulse;
        title=series?SERIES:VIDEO;
        this.name=PlaySessions.safe(name,60);
        key=PlaySessions.watchKey(item);
        position=ms;
        this.playing=playing;
        this.generation=generation;
        this.segment=segment;
    }
    private WatchMoment(WatchMoment clip,String prior,String reactions,String priorQuotes,long deliveredFrom){
        this.deliveredFrom=deliveredFrom;
        this.priorQuotes=priorQuotes;
        this.reactions=reactions;around=clip.around;card=clip.card;forum=clip.forum;chorus=clip.chorus;support=clip.support;supportMs=clip.supportMs;
        title=clip.title;name=clip.name;key=clip.key;position=clip.position;playing=clip.playing;
        generation=clip.generation;segment=clip.segment;bullet=clip.bullet;comment=clip.comment;notes=prior;
        bulletMs=clip.bulletMs;commentMs=clip.commentMs;pulse=clip.pulse;
    }
    WatchMoment withNotes(String prior){
        return notes.equals(prior)?this:new WatchMoment(this,prior,reactions,priorQuotes,deliveredFrom);
    }
    WatchMoment inViewing(long start){
        return deliveredFrom>=start?this:new WatchMoment(this,notes,reactions,priorQuotes,start);
    }
    WatchMoment withoutContext(){
        return notes.isEmpty()&&priorQuotes.isEmpty()&&deliveredFrom==0?this:new WatchMoment(this,"","","",0);
    }
    WatchMoment withReactions(String earlier){
        return withReactions(earlier,earlier);
    }
    WatchMoment withReactions(String earlier,String sources){
        return reactions.equals(earlier)&&priorQuotes.equals(sources)?this:new WatchMoment(this,notes,earlier,sources,deliveredFrom);
    }
    String playhead(){
        long sec=Math.max(0,position/1000);
        return position<0?"?":String.format(Locale.ROOT,"%02d:%02d",sec/60,sec%60);
    }
    String stamp(){
        // The displayed clock is whole seconds. Preserve the finer position
        // in the journal so a rewind within that second hides the later turn.
        String fraction=position>0&&position%1000!=0?String.format(Locale.ROOT,".%03d",position%1000):"";
        return key+"·"+playhead()+fraction+" ·"+(name.isEmpty()?"未命名":name);
    }
}
