package cn.xiaojing.duo;

/** A reference to an already approved sample, never a new capture or a new attachment.
 * Owned by one microphone request. No PCM, transcript or image copy. */
final class SpeechScene {
    static final long LIFE=12000;
    final PageHistory.Page page;
    final WatchMoment video,audience;
    private final String title,run;
    private final long opened;
    private final Object visit;

    private SpeechScene(PageHistory.Page page,WatchMoment video,WatchMoment live,long opened,Object visit,String title,String run){
        audience=live;
        this.page=page;this.video=video;this.opened=opened;this.visit=visit;
        this.title=title;this.run=run;
    }
    static SpeechScene game(PageHistory history,long version,long now,Object visit,String title,String run){
        PageHistory.Page page=history.latestBefore(version,now,1800);
        return page==null?null:new SpeechScene(page,null,null,now,visit,title,run);
    }
    static SpeechScene video(WatchFrames frames,WatchMoment live,long version,long now,String run){
        WatchMoment clip=frames.atOpening(live,version,now);
        PageHistory.Page page=frames.openingFrame(live,version,now);
        // A request for an audience quote needs only the player's clock,
        // including when screen sharing is off or the frame is too old.
        return live==null?null:new SpeechScene(page,clip,live,now,frames,live.title,run);
    }
    boolean owns(String title,String run,long version,Object visit){
        return this.visit==visit&&this.title.equals(title)&&this.run.equals(run)&&(page==null||version==page.version);
    }
    boolean nearSpeech(long first){
        long reference=page==null?opened:page.at;
        return first>=reference&&first-reference<=(video==null?1800:1600);
    }
    SpeechScene atFirstSound(long first){
        if(nearSpeech(first))return this;
        // The timeline may still be current even when its last image predates the tap.
        if(audience!=null&&first>=opened&&first-opened<=1600)
            return new SpeechScene(null,null,audience,opened,visit,title,run);
        return null;
    }
    // Caption evidence is available only in an authorized playback window.
    // Do the comparison locally. Never send the caption itself to the editor,
    // and never erase or silently discard a plausible user utterance.
    boolean resemblesPlayback(String heard,long now){
        if(audience==null||!audience.playing||now<opened||now>=expiresAt()||heard==null||heard.length()>240)return false;
        String part=compact(heard);
        if(part.length()<4)return false;
        return echoed(audience.card,part)||video!=null&&video!=audience&&echoed(video.card,part);
    }
    private static String compact(String s){
        return java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC)
            .toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    private static boolean echoed(String card,String text){
        String key="\n屏上字幕=";
        int start=card.indexOf(key);
        if(start<0)return false;
        String line=compact(card.substring(start+key.length()).split("\n",2)[0]);
        if(line.contains(text))return true;
        if(text.length()<7||text.length()>line.length())return false;
        // One ASR substitution inside a longer stretch is still suspect.
        for(int offset=0;offset<=line.length()-text.length();offset++){
            int n=0;
            for(int i=0;i<text.length()&&n<2;i++)
                if(text.charAt(i)!=line.charAt(offset+i))n++;
            if(n<=1)return true;
        }
        return false;
    }
    long expiresAt(){return (page==null?opened:page.at)+LIFE;}
    boolean relevant(String query,long now){
        // Requests for the newest screen and explicit comparisons use the
        // normal live capture and its existing two-page history.
        return now>=opened&&now<expiresAt()&&(page==null||page.valid(page.version,now))
            &&!query.matches("(?s).*(?:现在|此刻|最新|刚刚切到|对比|比较|比起|前后|上一[页幕帧张]|这两[幕页张]|不同|不一样|差别|变化|变了|多了|少了).*");
    }
}
