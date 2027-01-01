package cn.xiaojing.duo;

/** One microphone request. Only references to approved frames and a short,
 * local-only caption reference. Never copy PCM or keep a user transcript. */
final class SpeechScene {
    static final long LIFE=12000;
    final PageHistory.Page page;
    final WatchMoment video,audience;
    private final String title,run;
    private final long opened;
    private final Object visit;
    private String captions="";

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
        if(live==null)return null;
        SpeechScene scene=new SpeechScene(page,clip,live,now,frames,live.title,run);
        scene.notice(clip);scene.notice(live);
        return scene;
    }
    // The player allows one copy per 500 ms. If it arrives during the
    // opening syllable, prefer it over a slide left over from the last shot.
    boolean wantsSample(){
        return audience!=null&&audience.playing&&(page==null||opened-page.at>500);
    }
    SpeechScene withSample(WatchFrames frames,WatchMoment sample,long version,long at){
        if(visit!=frames||!wantsSample()||at<opened||at-opened>500||sample==null
                ||sample.generation!=audience.generation||sample.segment!=audience.segment
                ||!WatchFrames.timely(audience,sample,opened,at))return this;
        PageHistory.Page fresh=frames.openingFrame(sample,version,at);
        if(fresh==null||fresh.at!=at||fresh.position!=sample.position)return this;
        return replace(fresh,sample);
    }
    private SpeechScene replace(PageHistory.Page next,WatchMoment sample){
        SpeechScene scene=new SpeechScene(next,sample,audience,opened,visit,title,run);
        scene.captions=captions;
        return scene;
    }
    boolean owns(String title,String run,long version,Object visit){
        return this.visit==visit&&this.title.equals(title)&&this.run.equals(run)&&(page==null||version==page.version);
    }
    boolean nearSpeech(long first){
        long reference=page==null?opened:page.at;
        return first>=Math.min(opened,reference)&&first-reference<=(video==null?1800:1600);
    }
    SpeechScene atFirstSound(long first){
        if(nearSpeech(first))return this;
        // The timeline may still be current even when its last image predates the tap.
        if(audience!=null&&first>=opened&&first-opened<=1600)
            return replace(null,null);
        return null;
    }
    // Caption evidence is available only in an authorized playback window.
    // Do the comparison locally. Never send the caption itself to the editor,
    // and never erase or silently discard a plausible user utterance.
    void notice(WatchMoment live){
        if(live==null||audience==null||!live.playing||live.segment!=audience.segment
                ||!live.key.equals(audience.key)||!live.title.equals(audience.title))return;
        String key="\n屏上字幕=";
        int start=live.card.indexOf(key);
        if(start<0)return;
        String line=compact(live.card.substring(start+key.length()).split("\n",2)[0]);
        if(line.isEmpty()||captions.endsWith(line))return;
        String joined=captions+line;
        captions=joined.substring(Math.max(0,joined.length()-288));
    }
    boolean resemblesPlayback(String heard,long now){
        if(audience==null||!audience.playing||now<opened||now>=expiresAt()||heard==null||heard.length()>240)return false;
        String part=compact(heard);
        if(part.length()<4||captions.isEmpty())return false;
        if(captions.contains(part))return true;
        if(part.length()<7||part.length()>captions.length()+2)return false;
        // Best matching span (OpenSkydive voice_decide._near_part). Allow
        // skipped/inserted syllables as well as substitutions. Keep short
        // questions distinct, and send ambiguous speech to the editable draft.
        int[] row=new int[captions.length()+1];
        for(int i=1;i<=part.length();i++){
            int diag=row[0];row[0]=i;
            for(int j=1;j<row.length;j++){
                int before=row[j];
                row[j]=Math.min(diag+(part.charAt(i-1)==captions.charAt(j-1)?0:1),
                        1+Math.min(before,row[j-1]));
                diag=before;
            }
        }
        int edits=part.length()>=14?2:1;
        for(int distance:row)if(distance<=edits)return true;
        return false;
    }
    private static String compact(String s){
        return java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC)
            .toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    long expiresAt(){return (page==null?opened:page.at)+LIFE;}
    boolean relevant(String query,long now){
        return now>=opened&&now<expiresAt()&&(page==null||page.valid(page.version,now));
    }
}
