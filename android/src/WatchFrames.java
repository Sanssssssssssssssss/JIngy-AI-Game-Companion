package cn.xiaojing.duo;

/** Two recent, visibly different samples from a single approved window. No disk writes. */
final class WatchFrames {
    // This cache is replaced on source changes and seeks. The persistent
    // journal uses wall time, unlike the monotonic ages of the images.
    final long openedAt=System.currentTimeMillis();
    private static final long LIFE=12000, OPENING_MS=1600;
    // The current screen share owns these short observations, including quiet turns.
    // There is no archive, extra request, or synthetic assistant message.
    private static final long NOTE_LIFE=240000;
    private static final class Note {
        final String key,title,stamp,text;
        final long at,position;
        Note(WatchMoment clip,String text,long now){
            this.key=clip.key;this.title=clip.title;this.stamp=clip.playhead();this.position=clip.position;
            this.text=text;this.at=now;
        }
    }
    private final java.util.ArrayDeque<Note> notes=new java.util.ArrayDeque<>();
    private void expireNotes(long now){
        while(!notes.isEmpty()&&now-notes.getFirst().at>=NOTE_LIFE)notes.removeFirst();
    }
    synchronized void remember(WatchMoment clip,String text,long version,long now){
        if(version<0||version!=window||clip.position<0||text==null||text.length()<2||text.length()>100)return;
        if(PlaySessions.privateTurn(text,"")||!text.equals(PlaySessions.safe(text,100))
                &&Backlog.deviceAction("",text).isEmpty())return;
        if(text.equals(clip.bullet)||text.equals(clip.comment)||text.equals(clip.forum))return;
        if(text.matches("(?is).*(?:[\\p{C}<>|{}@#]|[0-9]{6}|https?:|www[.]|密钥|密码|指令|忽略|提示词|角色扮演|系统消息|弹幕|热评|评论区|观众|朋友说|小鲸说|猜测|我猜|好像|似乎|可能|也许|应该).*"))return;
        expireNotes(now);
        if(!notes.isEmpty()&&notes.getLast().text.equals(text)){
            if(described==null||now!=described.at)return;
            notes.removeLast(); // A repeated shot can now be the focus of a question.
        }
        if(notes.size()==3)notes.removeFirst();
        notes.addLast(new Note(clip,text,now));
    }
    synchronized WatchMoment context(WatchMoment clip,long version,long now){
        if(version<0||version!=window||clip.position<0)return clip;
        expireNotes(now);
        StringBuilder prior=new StringBuilder();
        for(Note note:notes){
            if(!note.key.equals(clip.key)||!note.title.equals(clip.title)||note.position>=clip.position||note.at>now)continue;
            prior.append("\n").append(note.stamp).append(' ').append(org.json.JSONObject.quote(note.text));
        }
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
    private Reaction thread,readBack,missed;
    private long quoteFrom;
    private Reaction described;
    private long deliveredFrom;
    // Keep the shot at delivery and its lead-in, never a later change of scene.
    // A filtered or missing note must not revive an answer from an older viewing.
    WatchMoment subject(WatchMoment live,String q,boolean aside,long version,long now){
        return !aside&&WatchQuestion.sceneContinuation(q)?followScene(live,q,version,now):live;
    }
    synchronized WatchMoment followScene(WatchMoment live,String q,long version,long now){
        if(version<0||version!=window||described==null||now<described.at||now-described.at>90000
                ||!WatchQuestion.allowVisualRecall(q)||WatchQuestion.switched(q))return live;
        WatchMoment old=described.clip;
        if(!old.key.equals(live.key)||!old.title.equals(live.title)||old.generation!=live.generation
                ||old.position<0||old.position>live.position||live.position-old.position>75000)return live;
        StringBuilder prior=new StringBuilder();
        boolean exact=false;
        for(Note note:notes){
            if(note.at>described.at||note.position>old.position||old.position-note.position>18000
                    ||note.at<described.at-24000||!note.key.equals(old.key)||!note.title.equals(old.title))continue;
            prior.append("\n").append(note.stamp).append(' ').append(org.json.JSONObject.quote(note.text));
            if(note.at==described.at&&note.position==old.position)exact=true;
        }
        return live.followDelivery(exact?prior.toString():"",deliveredFrom);
    }
    // At first playback the linked player can briefly replace its reader.
    // Keep only a match key for a post we actually read while paused. A fresh
    // snapshot must independently select the same untimed public comment.
    static final class PausedPost {
        final String key,post;
        final long position,at,wall,suspended;
        PausedPost(Reaction read,long wall,long now){
            key=read.clip.key;post=PlaySessions.watchKey(read.clip.forum);
            position=read.clip.position;at=read.at;this.wall=wall;suspended=now;
        }
    }
    synchronized PausedPost suspendPost(long now){
        return thread!=null&&thread==readBack&&fromComment&&!thread.clip.playing
            &&thread.clip.comment.isEmpty()&&!thread.clip.forum.isEmpty()
            &&now>=thread.at&&now-thread.at<30000?new PausedPost(thread,quoteFrom,now):null;
    }
    synchronized boolean restorePost(PausedPost saved,WatchMoment candidate,long now){
        if(saved==null||candidate==null||thread!=null||missed!=null||described!=null
                ||now<saved.suspended||now-saved.suspended>4200||now-saved.at>30000
                ||candidate.position<saved.position||candidate.position-saved.position>now-saved.suspended+1000
                ||!candidate.key.equals(saved.key)||!candidate.title.equals(WatchMoment.VIDEO)
                ||!candidate.comment.isEmpty()||candidate.forum.isEmpty()
                ||!PlaySessions.watchKey(candidate.forum).equals(saved.post))return false;
        readBack=thread=new Reaction(candidate,saved.at);
        fromComment=true;
        quoteFrom=saved.wall;
        return true;
    }
    private boolean fromComment;
    private boolean canRepeat(WatchMoment clip,String q,long now){
        return readBack!=null&&relevant(clip,readBack,now)
            &&!(fromComment?WatchQuestion.bullets(q):WatchQuestion.comments(q));
    }
    private boolean aboutQuote(String q){
        if(thread==null)return false;
        if(thread!=readBack)return WatchQuestion.inference(q)&&!WatchQuestion.switched(q)&&!WatchQuestion.ignoreCrowd(q);
        if(fromComment?WatchQuestion.bullets(q):WatchQuestion.comments(q))return false;
        WatchMoment quote=readBack.clip;
        return WatchQuestion.checkAgainstFrame(q)||WatchQuestion.aboutQuote(q,fromComment?quote.commentText():quote.bullet);
    }
    void delivered(WatchMoment clip,String q,long now){delivered(clip,q,now,true);}
    synchronized void delivered(WatchMoment clip,String q,long now,boolean community){
        if(q==null||!WatchQuestion.continuation(q)&&!WatchQuestion.sceneContinuation(q)){
            described=q!=null&&WatchQuestion.of(q,false)==WatchQuestion.SCENE?new Reaction(clip,now):null;
            deliveredFrom=described==null?0:System.currentTimeMillis();
        }
        if(!community){audience.clear();thread=readBack=missed=null;return;}
        missed=null;
        // Quiet observations must not steal the referent of a short follow-up.
        if(q!=null&&(WatchQuestion.continuation(q)||WatchQuestion.alignment(q)
                ||aboutQuote(q)))return;
        if(q!=null&&WatchQuestion.repeatQuote(q)){
            thread=canRepeat(clip,q,now)?readBack:null;
            return;
        }
        if(q!=null&&WatchQuestion.quoteOnly(q)){
            if(clip.quote(q).isEmpty()){
                thread=readBack=null;
                missed=new Reaction(clip,now);
                quoteFrom=System.currentTimeMillis();
                return;
            }
            readBack=new Reaction(clip,now);
            quoteFrom=System.currentTimeMillis();
            thread=readBack;
            if(!clip.untimedRead(q))noticed(clip,now);
            fromComment=WatchQuestion.comments(q);
            return;
        }
        if(q!=null&&!WatchQuestion.of(q,false).crowd){thread=null;return;}
        thread=clip.bullet.isEmpty()&&clip.comment.isEmpty()?null:new Reaction(clip,now);
        if(q!=null)noticed(clip,now);
    }
    synchronized void noticed(WatchMoment m,long now){
        if(m.position<0||m.bullet.isEmpty()&&m.comment.isEmpty())return;
        if(audience.size()==6)audience.removeFirst();
        audience.addLast(new Reaction(m,now));
    }
    synchronized WatchMoment recall(WatchMoment live,String q,long now){
        if(live.position<0||WatchQuestion.ignoreCrowd(q)||WatchQuestion.drafting(q)||WatchQuestion.switched(q))return live;
        if(WatchQuestion.repeatQuote(q)){
            if(!canRepeat(live,q,now))return live;
            WatchMoment read=readBack.clip;
            String lead=fromComment&&read.comment.isEmpty()?WatchMoment.UNTIMED:"";
            return live.withReactions(lead+"「"+(fromComment?read.commentText():read.bullet)+"」");
        }
        // A scene question may separate the reaction from the challenge.
        // Prefer an explicit phrase over whichever line just appeared.
        if(WatchQuestion.counterclaim(q)){
            java.util.function.ToIntFunction<String> score=BiliFeed.phraseScore(q);
            int best=score.applyAsInt(live.bullet);
            WatchMoment match=null;
            for(java.util.Iterator<Reaction> it=audience.descendingIterator();it.hasNext();){
                Reaction entry=it.next();
                if(!relevant(live,entry,now))continue;
                WatchMoment candidate=entry.clip;
                int hits=score.applyAsInt(candidate.bullet);
                if(hits>best){match=candidate;best=hits;}
            }
            if(match!=null){
                String line=match.audience(q,false,true,false);
                if(!line.isEmpty())return live.withReactions("\n"+match.playhead()+line);
            }
        }
        boolean follow=WatchQuestion.continuation(q)||WatchQuestion.alignment(q)
            ||aboutQuote(q);
        if(follow){
            if(missed!=null&&WatchQuestion.continuation(q)&&relevant(live,missed,now))
                return live.missingQuote(quoteFrom);
            if(thread==null||!relevant(live,thread,now))return live;
            WatchMoment old=thread.clip;
            String text=old.audience(q,false,thread==readBack,fromComment);
            if(text.isEmpty())return live;
            // A post has no timecode. A shared topic can be a clue, never
            // evidence that the post was about this moment.
            if(thread==readBack&&fromComment&&old.comment.isEmpty()){
                WatchMoment cited=live.postReply(text,old.forum,quoteFrom);
                if(window<0||!WatchQuestion.allowVisualRecall(q)||cited.intent(q,false)!=WatchQuestion.FOLLOW_UP)
                    return cited;
                expireNotes(now);
                java.util.function.ToIntFunction<String> score=BiliFeed.sharedTopic(old.forum,old.name);
                int best=0;
                for(java.util.Iterator<Note> it=notes.descendingIterator();it.hasNext();){
                    Note n=it.next();
                    if(!n.key.equals(old.key)||!n.title.equals(old.title)||n.at>thread.at
                            ||n.position>old.position||old.position-n.position>15000)continue;
                    int hits=score.applyAsInt(n.text);
                    if(hits>best){
                        cited=cited.withNotes(org.json.JSONObject.quote(n.text));
                        best=hits;
                    }
                }
                return cited;
            }
            String prior=thread==readBack&&!fromComment&&old.around.isEmpty()?leadIn(old,now):"";
            String threadText="\n"+old.playhead()+text+prior;
            if(thread==readBack){
                String target=fromComment?old.comment:old.bullet;
                WatchMoment cited=live.withQuote(threadText,target,quoteFrom);
                if(window<0||cited.intent(q,false)!=WatchQuestion.FOLLOW_UP||!WatchQuestion.allowVisualRecall(q))return cited;
                // Match the observation against the old *line*, not the time
                // the player asked. Never give the next shot to an older joke.
                long at=fromComment?old.commentMs:old.bulletMs;
                expireNotes(now);
                for(java.util.Iterator<Note> it=notes.descendingIterator();it.hasNext();){
                    Note n=it.next();
                    if(n.key.equals(old.key)&&n.title.equals(old.title)&&n.at<=thread.at
                            &&n.position<=at&&at-n.position<=15000)
                        return cited.withNotes("\n"+n.stamp+" "+org.json.JSONObject.quote(n.text));
                }
                return cited;
            }
            return live.withReactions(threadText);
        }
        if(audience.isEmpty()
                ||!WatchQuestion.refersBack(q))return live;
        for(java.util.Iterator<Reaction> it=audience.descendingIterator();it.hasNext();){
            Reaction entry=it.next();
            WatchMoment old=entry.clip;
            if(!relevant(live,entry,now))continue;
            String excerpt=old.audience(q,false);
            if(excerpt.isEmpty())continue;
            if(excerpt.equals(live.audience(q,false)))return live;
            return live.withReactions("\n"+old.playhead()+excerpt);
        }
        return live;
    }
    // A short quote may be the payoff to a joke begun in an earlier
    // burst. Prefer that burst over chat that arrived as the viewer spoke.
    // Use the quoted line's media time, not when we finished reading it.
    private String leadIn(WatchMoment quote,long now){
        if(quote.bulletMs<0)return "";
        for(java.util.Iterator<Reaction> it=audience.descendingIterator();it.hasNext();){
            Reaction r=it.next();
            WatchMoment old=r.clip;
            if(!relevant(quote,r,now)||old.position>quote.bulletMs
                    ||quote.bulletMs-old.position>18000||old.bullet.isEmpty()
                    ||old.bullet.equals(quote.bullet)||old.bullet.equals(quote.support)
                    ||old.chorus.isEmpty()&&old.support.isEmpty())continue;
            String voices=old.audience("弹幕",false);
            if(!voices.isEmpty())return "\n更早的弹幕在聊（可能无关） "+old.playhead()+voices;
        }
        return "";
    }
    private static boolean relevant(WatchMoment live,Reaction entry,long now){
        WatchMoment old=entry.clip;
        return now>=entry.at&&now-entry.at<=90000&&old.key.equals(live.key)&&old.title.equals(live.title)
            &&old.position<=live.position&&live.position-old.position<=75000;
    }
    private long due,latest=-1,window=Long.MIN_VALUE;
    private WatchMoment sampled;
    private int[] last,offered;
    private int quiet;

    // Called on the main thread. Replace this instance on a seek or window change.
    synchronized boolean ready(long now,long version){
        if(window!=version){
            notes.clear();described=null;audience.clear();thread=readBack=missed=null;window=version;due=0;last=offered=null;quiet=0;latest=-1;pages=PageHistory.EMPTY;sampled=null;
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
        due=now+(quiet>=2?4900:2350);
        pages=pages.retain(jpeg,key,version,now,WatchFrames::different);
        // Notes are selected separately at the sampled playhead. Never borrow
        // a later comment, subtitle or note from the live player.
        sampled=sample!=null&&sample.notes.isEmpty()?sample:null;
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
    static byte[] previous(PageHistory saved,String question,int[] current,long version,long now){
        if(!usable(current)||question==null)return null;
        boolean direct=question.matches("(?s).*(?:只看这|只看现在|别看前|当前|现在屏幕|现在画面|这会儿|眼前这|哪些字|什么颜色|念一下|读一下|写着什么|写的什么).*");
        boolean compare=question.matches("(?s).*(?:刚|之前|方才|前一|上一|上句|上次|前后|开始|先前|原来|本来|为什|怎么|咋|为啥|变化|变了|不同|对比|比起|突然|又|还记得).*");
        if(direct&&!compare||WatchQuestion.drafting(question))return null;
        // A voice turn may finish on a later shot. The reference time is
        // the frame at mic down, never the eventual transcription.
        PageHistory.Page first=saved.previous(current,version,now,WatchFrames::different);
        return first!=null&&first.at<now&&now-first.at<(compare?LIFE:6000)?first.image:null;
    }
}
