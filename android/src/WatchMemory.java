package cn.xiaojing.duo;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Select delivered turns in the current viewing category and save. */
final class WatchMemory {
    private static final Pattern STAMP=Pattern.compile("[A-Za-z]{12}·(?:([0-9]{2,5}):([0-5][0-9])(?:\\.([0-9]{3}))?|[?]) ·(.+)");
    private static final Pattern LAST_EPISODE=Pattern.compile("[上前]一?[集话]");
    private static final Pattern LAST=Pattern.compile(LAST_EPISODE.pattern()
        +"|[上前]一?(?:部(?!分)|[个条支段]?(?:视频|番剧?|动画|片子|短片))"
        +"|上[次回](?:一起)?[看追]过?的那?(?:[集话部]|[个条]?视频|片子?)");
    // Looking at a phone or chasing a bus is an action within a scene.
    // Require a viewing reference before searching other works.
    private static final Pattern OTHER=Pattern.compile("(?:之前|以前|上次|上回|那次|原来)(?:一起)?(?:看(?!见|到)|追)(?:过|完)?"
        +"(?=的|[《“]|[^，,。？！!?；;\\n]{0,14}(?:时|那会儿|那次|视频|番剧?|动画|电影|片子))|那[部集话]|那[个条]视频");
    private static final Pattern JOKE=Pattern.compile("梗|笑话|外号|绰号|暗号|代号|昵称|[起取](?:的|了)?(?:什么|啥)?名|改叫|约定");
    private static final Pattern SHARED_NAME=Pattern.compile("(?:咱[俩们]?|我[们俩]?|你我).{0,8}(?:管|把).{1,12}叫(?:什么|啥)");
    private static final Pattern PAST=Pattern.compile("上次|上回|那次|以前|之前|老梗|旧梗");
    private static final Pattern CURRENT=Pattern.compile("(?:本|这一?)[集话]|这(?:一)?[个条]视频");
    private static final Pattern STOP=Pattern.compile("(?:别|不要|不用|不许|不想).{0,4}(?:提|讲|说|聊|回忆|回顾|翻)");
    private static final Pattern NOISE=Pattern.compile(
            "还记得|记不记得|来着|上次|上回|之前|以前|我们|咱们|咱俩|你说|我说|那个|这个|怎么|什么|是不是|说过|叫啥|一下|到底|一起|帮我|[\\p{P}\\s]");
    private static final Pattern CHANGE=Pattern.compile("改叫|改名|改成|换成|更正|纠正|作废|收回|记错|说错");
    private static final Pattern RENAME=Pattern.compile("^(?:不对|等等|算了|还是|以后|改口|那就|[\\p{P}\\s]){0,5}(?:改叫|改名|改成|换成)");
    private static final Pattern CUE=Pattern.compile("叫|名|号|约|说好|改|换成|梗|更正|纠正|作废|收回|记错|说错");
    private static final Pattern REPEAT=Pattern.compile("记得|来着|叫什么|叫啥|(?:梗|绰号|外号|暗号).{0,10}(?:什么|是啥|[?？])");
    private static final Pattern REVISIT=Pattern.compile("开场|开头|起初|一开始|当时|最初|最早|前面|之前|早先|当初|说过|讲过|提过|还记得|来着|复盘");
    private static final Pattern PREDICT=Pattern.compile("押|赌|猜|预测");
    private static final Pattern PROMISE=Pattern.compile("说好|说定|约好|约定|约在|商量|答应|承诺|共识");
    private static final Pattern BET_RECALL=Pattern.compile("(?:押|赌|猜|预测)(?:过|了|的|中|对|错)|打的赌|赌约");
    private static final Pattern EPISODE=Pattern.compile("(?i)第\\s*([0-9]{1,4}|[一二三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九])\\s*[集话]"
        +"|(?<![a-z])ep(?:isode)?[.：:#_\\s-]*([0-9]{1,4})(?![a-z0-9]|\\s*[.~～-]\\s*[0-9])");
    private static final Pattern WORK=Pattern.compile("\\p{L}");

    private final WatchMoment clip;
    private final boolean aside,previous,adjacent,cross,compare,joke,recall,prediction,promise;
    private final String here;
    private final Episode episode;
    private final Set<String> terms=new LinkedHashSet<>();

    WatchMemory(WatchMoment clip,boolean aside,String query){
        this.clip=clip;this.aside=aside;here=clip.key+"·";
        String q=aside||query==null||STOP.matcher(query).find()?"":query;
        previous=LAST.matcher(q).find();
        adjacent=LAST_EPISODE.matcher(q).find();
        boolean other=OTHER.matcher(q).find();
        // "叫什么" by itself asks for an identity, not a nickname we coined
        // together. A previous episode still has its own explicit route.
        joke=(JOKE.matcher(q).find()||SHARED_NAME.matcher(q).find())
            &&(previous||other||PAST.matcher(q).find()||DialogueContext.callback(q));
        boolean history=clip.position>=0&&(previous||other||joke&&PAST.matcher(q).find()&&!CURRENT.matcher(q).find());
        episode=history&&(adjacent||WatchMoment.SERIES.equals(clip.title))?Episode.parse(clip.name):null;
        cross=history&&(!adjacent||episode!=null);
        compare=cross&&CURRENT.matcher(q).find();
        prediction=PREDICT.matcher(q).find();
        promise=PROMISE.matcher(q).find();
        recall=!cross&&!joke&&!q.isEmpty()&&(DialogueContext.playerRecall(q)
            ||(BET_RECALL.matcher(q).find()||promise||CHANGE.matcher(q).find()||REVISIT.matcher(q).find())
                &&q.matches(".*(?:谁|哪|什么|怎么|多少|记得|来着|[？?呢吗]).*"));
        if(!cross&&!joke&&!recall)return;
        String subject=OTHER.matcher(LAST.matcher(q).replaceAll(" ")).replaceAll(" ");
        if(recall||compare)subject=REVISIT.matcher(CURRENT.matcher(subject).replaceAll(" ")).replaceAll(" ");
        if(prediction)
            Collections.addAll(terms,"猜","赌","押");
        for(String word:NOISE.split(JOKE.matcher(subject).replaceAll(" ")))
            for(int i=0;i+1<word.length()&&terms.size()<24;i++)terms.add(word.substring(i,i+2));
    }

    static List<DialogueContext.Round> read(WatchMoment clip,Backlog log,String run,boolean aside,
                                           String query,boolean screen,BooleanSupplier stopped){
        if(log==null||stopped.getAsBoolean())return new ArrayList<>();
        WatchMemory request=new WatchMemory(clip,aside,query);
        List<Backlog.Entry> tail=log.fetch(clip.title,run,0,64,stopped);
        // Replaying a video can put the same question at the same timestamp
        // with a different answer. Save prior visits for deliberate callbacks.
        WatchQuestion intent=clip.intent(query,aside);
        boolean local=aside||!request.cross&&!request.joke&&!request.recall&&
            (intent==WatchQuestion.SCENE||intent==WatchQuestion.COMPARE||intent==WatchQuestion.DISCUSSION);
        if(clip.deliveredFrom>0&&(local||intent==WatchQuestion.FOLLOW_UP)){
            List<Backlog.Entry> current=new ArrayList<>();
            for(Backlog.Entry e:tail)if(e.time>=clip.deliveredFrom&&e.seen.startsWith(request.here))
                current.add(e);
            return request.select(current,screen,stopped);
        }
        if(tail.size()<64){
            if(!stopped.getAsBoolean())indexes.remove(log);
            return request.select(tail,screen,stopped);
        }
        if(request.cross||request.joke||request.recall)
            return request.archive(log,run,tail,screen,stopped);
        // Ordinary turns normally need just one page. Never walk the full log
        // to prepare a spontaneous aside.
        List<DialogueContext.Round> recent=request.select(tail,screen,stopped);
        if(stopped.getAsBoolean())return new ArrayList<>();
        if(recent.size()==(aside?2:8))return recent;
        List<Backlog.Entry> older=log.fetch(clip.title,run,tail.get(0).id,320,stopped);
        if(stopped.getAsBoolean())return new ArrayList<>();
        if(older.isEmpty())return recent;
        older.addAll(tail);
        Index cached=indexes.get(log);
        if(!aside&&older.size()==384&&cached!=null&&cached.valid(clip.title,run,tail)){
            // After a large rewind, even the last few hundred entries can all
            // belong to a later scene. A new item with no history stays cheap.
            Matcher mark=STAMP.matcher("");
            for(Backlog.Entry e:older)if(e.seen.startsWith(request.here)&&mark.reset(e.seen).matches()
                    &&!request.visible(mark))return request.archive(log,run,tail,screen,stopped);
        }
        return request.select(older,screen,stopped);
    }

    // Skip blocks which cannot supply an answer. The hints contain no dialogue
    // or titles. A hit always goes back through Backlog and the normal filters.
    private static final int PAGE=128;
    private static final long BUILD_NS=1_650_000_000L,SEARCH_NS=2_000_000_000L;
    // Overlap cold file opens only while building the viewing index. No queued
    // scans, no shared application workers and no additional resident cache.
    private static final ExecutorService AHEAD=new ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,
        new SynchronousQueue<>(),r->{Thread t=new Thread(r,"whale-watch-index");t.setDaemon(true);return t;},
        new ThreadPoolExecutor.CallerRunsPolicy());
    private static final class Page {
        final long first,last;
        final Map<String,Long> starts=new HashMap<>();
        final BitSet words=new BitSet(8192);
        long earliest=Long.MAX_VALUE;
        boolean unknown,names,bets,promises;
        private static int slot(String s,int i){return (s.charAt(i)*40503+s.charAt(i+1))&8191;}
        private void add(String value){
            for(int i=0;i+1<value.length();i++)words.set(slot(value,i));
        }
        Page(List<Backlog.Entry> entries){
            first=entries.get(0).id;last=entries.get(entries.size()-1).id;
            Matcher mark=STAMP.matcher("");
            for(Backlog.Entry e:entries){
                if(!mark.reset(e.seen).matches())continue;
                starts.putIfAbsent(e.seen.substring(0,13),e.id);
                if(e.answer.isEmpty())continue;
                if(mark.group(1)==null)unknown=true;
                else earliest=Math.min(earliest,millis(mark));
                add(e.question);add(e.answer);add(mark.group(4));
                if(!names)names=CUE.matcher(e.question).find()||JOKE.matcher(e.answer).find()||e.mood.equals("吐槽");
                if(!bets)bets=PREDICT.matcher(e.question).find()||PREDICT.matcher(e.answer).find();
                if(!promises)promises=PROMISE.matcher(e.question).find();
            }
        }
        boolean relevant(WatchMemory q){
            if(q.joke&&names||q.prediction&&bets||q.promise&&promises)return true;
            for(String term:q.terms)if(term.length()==2&&words.get(slot(term,0)))return true;
            return false;
        }
    }
    // One immutable index per live journal. Recheck the anchor after writes
    // from another Activity. Entries never supply text from this index.
    private static final Map<Backlog,Index> indexes=Collections.synchronizedMap(new WeakHashMap<>());
    private static final class Index {
        final String title,run;
        final long end,time;
        final int stamp;
        final List<Page> pages=new ArrayList<>();
        Index(String title,String run,Backlog.Entry last){
            this.title=title;this.run=run;end=last.id;time=last.time;stamp=last.seen.hashCode();
        }
        boolean valid(String group,String id,List<Backlog.Entry> tail){
            if(!title.equals(group)||!run.equals(id))return false;
            for(Backlog.Entry e:tail)if(e.id==end)return e.time==time&&e.seen.hashCode()==stamp;
            return false;
        }
    }

    private List<DialogueContext.Round> archive(Backlog log,String run,List<Backlog.Entry> tail,
                                                boolean screen,BooleanSupplier stopped){
        boolean deep=cross||joke||recall;
        long start=System.nanoTime();
        BooleanSupplier expired=()->stopped.getAsBoolean()||System.nanoTime()-start>SEARCH_NS;
        Backlog.Entry latest=tail.get(tail.size()-1);
        long floor=Math.max(1,latest.id-Backlog.CAPACITY+1);
        Index old=indexes.get(log);
        if(old!=null&&old.end>=floor&&old.end<tail.get(0).id&&deep
                &&old.title.equals(clip.title)&&old.run.equals(run)){
            if(!old.valid(clip.title,run,log.fetch(clip.title,run,old.end+1,1,expired)))old=null;
        }else if(old!=null&&!old.valid(clip.title,run,tail))old=null;
        if(!deep&&old==null)return select(tail,screen,stopped);
        if(old!=null)for(Backlog.Entry entry:tail)if(entry.id==old.end)latest=entry;
        Index index=new Index(clip.title,run,latest);
        long cursor=index.end+1;
        // Only an explicit recall may extend coverage. Large cold archives
        // resume on the next request instead of monopolising a reply worker.
        while(cursor>floor){
            if(stopped.getAsBoolean())return new ArrayList<>();
            if(old!=null&&cursor==old.end+1){
                for(Page page:old.pages){
                    if(page.first<floor)break;
                    index.pages.add(page);
                    cursor=page.first;
                }
                old=null;
                continue;
            }
            if(!deep||System.nanoTime()-start>=BUILD_NS)break;
            int count=(int)Math.min(1024,cursor-(old==null?floor:old.end+1));
            List<Backlog.Entry> batch=log.fetch(clip.title,run,cursor,count,expired,AHEAD);
            if(batch.isEmpty())break;
            for(int end=batch.size();end>0;end-=PAGE){
                if(stopped.getAsBoolean())return new ArrayList<>();
                index.pages.add(new Page(batch.subList(Math.max(0,end-PAGE),end)));
            }
            cursor=batch.get(0).id;
            if(old!=null&&cursor<old.end+1)old=null; // A corrupt line may have advanced past the anchor.
            if(batch.size()<count)break;
        }
        if(deep&&!stopped.getAsBoolean())indexes.put(log,index);
        // Until the first visit is known, even a plausible neighbouring
        // episode could be from a later visit after a rewind.
        boolean allowPast=cross&&cursor<=floor;
        long boundary=Long.MAX_VALUE;
        if(allowPast){
            for(Page p:index.pages)boundary=Math.min(boundary,p.starts.getOrDefault(here,Long.MAX_VALUE));
            for(Backlog.Entry e:tail)if(e.seen.startsWith(here))boundary=Math.min(boundary,e.id);
        }
        int recent=0,prior=0;
        String last="";
        Matcher mark=STAMP.matcher("");
        List<Backlog.Entry> rows=new ArrayList<>();
        List<Backlog.Entry> page=tail;
        int i=0;
        while(page!=null){
            for(int j=page.size()-1;j>=0;j--){
                if((j&63)==0&&stopped.getAsBoolean())return new ArrayList<>();
                Backlog.Entry e=page.get(j);
                if(!allowPast&&!e.seen.startsWith(here))continue;
                rows.add(e);
                if(e.answer.isEmpty()||!mark.reset(e.seen).matches())continue;
                if(e.seen.startsWith(here)){
                    if(visible(mark))recent++;
                }else if(allowPast&&e.id<boundary&&mark.group(1)!=null&&earlier(mark.group(4))
                        &&(!previous||e.seen.startsWith(last))){
                    prior++;
                    if(previous&&last.isEmpty())last=e.seen.substring(0,here.length());
                }
            }
            page=null;
            while(i<index.pages.size()){
                if(stopped.getAsBoolean())return new ArrayList<>();
                Page p=index.pages.get(i++);
                long before=Math.min(tail.get(0).id,p.last+1);
                if(before<=p.first)continue;
                boolean same=p.starts.containsKey(here)&&(clip.position<0?p.unknown:p.earliest<=clip.position);
                boolean foreign=allowPast&&p.first<boundary;
                boolean anchor=p.first<=boundary&&boundary<=p.last;
                if(!anchor&&!(same&&recent<8||foreign&&prior<2)
                    &&!((foreign||same&&(recall||compare||joke&&!previous))&&p.relevant(this)))continue;
                page=log.fetch(clip.title,run,before,(int)(before-p.first),expired);
                if(page.isEmpty())return new WatchMemory(clip,false,"").select(tail,screen,stopped);
                break;
            }
        }
        Collections.reverse(rows);
        List<DialogueContext.Round> result=select(rows,screen,expired);
        return expired.getAsBoolean()?new WatchMemory(clip,false,"").select(tail,screen,stopped):result;
    }

    private static int number(String text){
        if(Character.isDigit(text.charAt(0)))return Integer.parseInt(text);
        String digits="零一二三四五六七八九";
        int ten=text.indexOf('十');
        if(ten<0)return digits.indexOf(text);
        return (ten==0?1:digits.indexOf(text.charAt(0)))*10+(text.endsWith("十")?0:digits.indexOf(text.charAt(ten+1)));
    }
    private static final class Episode {
        final String work;
        final int index;
        Episode(String work,int index){this.work=work;this.index=index;}
        static Episode parse(String title){
            Matcher m=EPISODE.matcher(title);
            if(!m.find())return null;
            String work=title.substring(0,m.start()).trim();
            // A bare ep ID, an isolated ordinal and a compilation cannot prove adjacency.
            if(!WORK.matcher(work).find())return null;
            int index=number(m.group(1)==null?m.group(2):m.group(1));
            return index>0&&!m.find()?new Episode(work,index):null;
        }
    }
    // “上一集” needs a verified predecessor. “上次看过的” can recall a different work.
    private boolean earlier(String title){
        if(episode==null)return !adjacent;
        Episode old=Episode.parse(title);
        if(old==null||!old.work.equalsIgnoreCase(episode.work))return !adjacent;
        int gap=episode.index-old.index;
        return adjacent?gap==1:gap>0;
    }

    boolean atPlayhead(String stamp){
        if(!stamp.startsWith(here))return false;
        Matcher mark=STAMP.matcher(stamp);
        return mark.matches()&&visible(mark);
    }
    // A known playhead can never verify an unknown position or vice versa.
    private boolean visible(Matcher mark){
        if(mark.group(1)==null)return clip.position<0;
        return clip.position>=0&&millis(mark)<=clip.position;
    }
    private static long millis(Matcher mark){
        return Long.parseLong(mark.group(1))*60000+Long.parseLong(mark.group(2))*1000
            +(mark.group(3)==null?0:Integer.parseInt(mark.group(3)));
    }

    private int rank(Backlog.Entry e,String title){
        int score=0;
        for(String term:terms){
            if(!recall&&title.contains(term))score+=8;
            if(e.question.contains(term)||e.answer.contains(term))score+=4;
        }
        if(recall){
            if(prediction&&(PREDICT.matcher(e.answer).find()||PREDICT.matcher(e.question).find()))score+=8;
            if(promise&&PROMISE.matcher(e.question).find())score+=8;
            if(score>0&&CHANGE.matcher(e.question).find())score+=3;
            return score;
        }
        if(joke){
            // Do not promote a subsequent question quoting a nickname above its definition.
            String q=e.question;
            if(REPEAT.matcher(q).find())return 0;
            if(CUE.matcher(q).find()&&!q.contains("？")&&!q.contains("?")){
                if(CHANGE.matcher(q).find()||DialogueContext.named(q)||JOKE.matcher(q).find())score+=2;
            }
            if(score==0&&(JOKE.matcher(e.answer).find()||e.mood.equals("吐槽")))score++;
        }
        return score;
    }

    private DialogueContext.Round round(Backlog.Entry e){
        String prefix="";
        if(!e.seen.startsWith(here)){
            String title=e.seen.substring(e.seen.indexOf(" ·")+2);
            prefix="[另一次观看「"+title+"」，不属于这一幕] ";
        }
        String at=e.seen.substring(here.length(),e.seen.indexOf(" ·"));
        String clock=(prefix.isEmpty()?"[片内 ":"[旧片 ")+at+"] ";
        return new DialogueContext.Round(e.time,e.question.isEmpty()?"":clock+e.question,
            prefix+e.answer,e.seen.substring(here.length()));
    }

    List<DialogueContext.Round> select(List<Backlog.Entry> rows,boolean screen,BooleanSupplier stopped){
        // A → B → A: even an explicit request from A cannot reach B's conversation.
        // Journal order is authoritative. Wall clocks can collide or go backwards.
        int boundary=rows.size();
        if(cross)for(int i=0;i<rows.size();i++){
            if((i&63)==0&&stopped.getAsBoolean())return new ArrayList<>();
            if(rows.get(i).seen.startsWith(here)){boundary=i;break;}
        }
        int limit=aside?2:8;
        List<Integer> recent=new ArrayList<>();
        int best=-1,next=-1,high=-1,low=-1,rename=-1;
        int local=-1,localNext=-1,localScore=0,localLow=0;
        String last="",source="";
        Matcher mark=STAMP.matcher("");
        for(int i=rows.size()-1;i>=0;i--){
            if((i&63)==0&&stopped.getAsBoolean())return new ArrayList<>();
            Backlog.Entry e=rows.get(i);
            if(e.answer.isEmpty()||aside&&!e.question.isEmpty())continue;
            boolean same=e.seen.startsWith(here);
            if(same&&recent.size()==limit&&!recall&&!compare&&(!joke||previous))continue;
            if(!same&&(!cross||i>=boundary||!e.seen.startsWith(last)))continue;
            if(!mark.reset(e.seen).matches())continue;
            if(same){
                if(!visible(mark))continue;
                if(recent.size()<limit)recent.add(i);
                if(compare){
                    // Rank the two sides independently. A hit in a prior work
                    // must not crowd out the matching fact early in this one.
                    int score=rank(e,"");
                    if(score>localScore){
                        localNext=local;localLow=localScore;
                        local=i;localScore=score;
                    }else if(score>localLow){localNext=i;localLow=score;}
                    continue;
                }
                if(!cross&&!joke&&!recall&&recent.size()==limit)break;
                if(!recall&&(!joke||previous))continue;
            }else{
                if(mark.group(1)==null||!earlier(mark.group(4)))continue;
                if(previous&&last.isEmpty())last=e.seen.substring(0,here.length());
            }
            int score=rank(e,mark.group(4));
            if((joke||recall)&&score==0)continue;
            // "改叫饭碗" can omit the subject. Pair such a correction only with
            // the preceding declaration in the same work, never across a rewind.
            boolean change=joke&&RENAME.matcher(e.question).find();
            boolean declaration=joke&&!change&&CUE.matcher(e.question).find()&&DialogueContext.named(e.question);
            if(declaration&&rename>i&&rows.get(rename).seen.regionMatches(0,e.seen,0,here.length())
                    &&(score>high||best==rename)){
                best=i;next=rename;low=high=Math.max(score,high);source=e.seen.substring(0,here.length());
                rename=-1;continue;
            }
            if(change&&rename<0)rename=i;
            if(declaration)rename=-1;
            // Reserve up to two exchanges from one work. Ties prefer newer rows.
            if(score>high){
                if(best>=0&&e.seen.startsWith(source)){next=best;low=high;}
                else {next=-1;low=-1;}
                best=i;high=score;source=e.seen.substring(0,here.length());
            }else if(score>low&&e.seen.startsWith(source)){next=i;low=score;}
            if(previous&&terms.isEmpty()&&!joke&&next>=0)break;
        }
        if(stopped.getAsBoolean())return new ArrayList<>();
        SortedMap<Integer,DialogueContext.Round> selected=new TreeMap<>();
        if(best>=0)selected.put(best,round(rows.get(best)));
        if(local>=0)selected.put(local,round(rows.get(local)));
        if(localNext>=0)recent.add(0,localNext);
        if(next>=0)recent.add(0,next);
        // Keep the recalled pair even with a frame and long recent turns. Use the
        // same prompt budget as PocketAgent so its final trim won't remove it.
        for(int i:recent){
            if(selected.size()>=limit)break;
            if(selected.containsKey(i))continue;
            selected.put(i,round(rows.get(i)));
            if(best>=0||local>=0){
                List<DialogueContext.Round> bounded=new ArrayList<>(selected.values());
                DialogueContext.bound(bounded,screen,aside);
                if(bounded.size()<selected.size())selected.remove(i);
            }
        }
        return new ArrayList<>(selected.values());
    }
}
