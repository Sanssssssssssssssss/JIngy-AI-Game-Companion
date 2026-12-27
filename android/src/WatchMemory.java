package cn.xiaojing.duo;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Select delivered turns in the current viewing category and save. */
final class WatchMemory {
    private static final Pattern STAMP=Pattern.compile("[A-Za-z]{12}·(?:([0-9]{2,5}):([0-5][0-9])|[?]) ·(.+)");
    private static final Pattern LAST=Pattern.compile("(?:上|前)一?(?:[集话]|部(?!分)|[个条支段]?(?:视频|番剧?|动画|片子|短片))");
    private static final Pattern OTHER=Pattern.compile("(?:之前|以前|上次|上回|那次|原来)(?:一起)?(?:看(?!见|到)|追)|那[部集话]|那[个条]视频");
    private static final Pattern JOKE=Pattern.compile("梗|笑话|外号|绰号|暗号|代号|昵称|[起取]的名|改叫|约定|叫(?:什么|啥)");
    private static final Pattern PAST=Pattern.compile("上次|上回|那次|以前|之前|老梗|旧梗");
    private static final Pattern CURRENT=Pattern.compile("(?:本|这一?)[集话]|这(?:一)?[个条]视频");
    private static final Pattern STOP=Pattern.compile("(?:别|不要|不用|不许|不想).{0,4}(?:提|讲|说|聊|回忆|回顾|翻)");
    private static final Pattern NOISE=Pattern.compile(
            "还记得|记不记得|来着|上次|上回|之前|以前|我们|咱们|咱俩|你说|我说|那个|这个|怎么|什么|是不是|说过|叫啥|一下|到底|一起|帮我|[\\p{P}\\s]");
    private static final Pattern CHANGE=Pattern.compile("改叫|改名|改成|换成|更正|纠正|作废|收回|记错|说错");
    private static final Pattern RENAME=Pattern.compile("^(?:不对|等等|算了|还是|以后|改口|那就|[\\p{P}\\s]){0,5}(?:改叫|改名|改成|换成)");
    private static final Pattern CUE=Pattern.compile("叫|名|号|约|说好|改|换成|梗|更正|纠正|作废|收回|记错|说错");
    private static final Pattern REPEAT=Pattern.compile("记得|来着|叫什么|叫啥|(?:梗|绰号|外号|暗号).{0,10}(?:什么|是啥|[?？])");
    private static final Pattern EPISODE=Pattern.compile("^(.*?)第\\s*([0-9]{1,4}|[一二三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九])\\s*[集话]");

    private final WatchMoment clip;
    private final boolean aside,previous,cross,joke;
    private final String here;
    private final Matcher episode;
    private final Set<String> terms=new LinkedHashSet<>();

    WatchMemory(WatchMoment clip,boolean aside,String query){
        this.clip=clip;this.aside=aside;here=clip.key+"·";
        String q=aside||query==null||STOP.matcher(query).find()?"":query;
        previous=LAST.matcher(q).find();
        boolean other=OTHER.matcher(q).find();
        joke=JOKE.matcher(q).find()&&(previous||other||PAST.matcher(q).find()||DialogueContext.callback(q));
        cross=clip.position>=0&&(previous||other||joke&&PAST.matcher(q).find()&&!CURRENT.matcher(q).find());
        Matcher m=EPISODE.matcher(clip.name);
        episode=cross&&WatchMoment.SERIES.equals(clip.title)&&m.find()?m:null;
        if(!cross&&!joke)return;
        String subject=LAST.matcher(OTHER.matcher(q).replaceAll(" ")).replaceAll(" ");
        if(subject.contains("猜")||subject.contains("赌")||subject.contains("押"))
            Collections.addAll(terms,"猜","赌","押");
        for(String word:NOISE.split(JOKE.matcher(subject).replaceAll(" ")))
            for(int i=0;i+1<word.length()&&terms.size()<24;i++)terms.add(word.substring(i,i+2));
    }

    static List<DialogueContext.Round> read(WatchMoment clip,Backlog log,String run,boolean aside,
                                           String query,boolean screen,BooleanSupplier stopped){
        if(log==null)return new ArrayList<>();
        WatchMemory request=new WatchMemory(clip,aside,query);
        if(request.cross||request.joke)
            return request.select(log.fetch(clip.title,run,0,Backlog.CAPACITY,stopped),screen,stopped);
        // Most ordinary turns need one page. Seek back only for sparse asides or a rewind.
        List<Backlog.Entry> tail=log.fetch(clip.title,run,0,64,stopped);
        List<DialogueContext.Round> recent=request.select(tail,screen,stopped);
        if(stopped.getAsBoolean())return new ArrayList<>();
        if(tail.size()<64||recent.size()==(aside?2:8))return recent;
        List<Backlog.Entry> older=log.fetch(clip.title,run,tail.get(0).id,320,stopped);
        if(stopped.getAsBoolean())return new ArrayList<>();
        if(older.isEmpty())return recent;
        older.addAll(tail);
        return request.select(older,screen,stopped);
    }

    private static int number(String text){
        if(Character.isDigit(text.charAt(0)))return Integer.parseInt(text);
        String digits="零一二三四五六七八九";
        int ten=text.indexOf('十');
        if(ten<0)return digits.indexOf(text);
        return (ten==0?1:digits.indexOf(text.charAt(0)))*10+(text.endsWith("十")?0:digits.indexOf(text.charAt(ten+1)));
    }
    // Watch order is not episode order. An explicit title can disqualify a later episode,
    // but a public ep ID by itself cannot establish adjacency.
    private boolean earlier(String title){
        if(episode==null)return true;
        Matcher old=EPISODE.matcher(title);
        if(!old.find())return true;
        if(!old.group(1).trim().equals(episode.group(1).trim()))return !previous;
        int gap=number(episode.group(2))-number(old.group(2));
        return previous?gap==1:gap>0;
    }

    // A known playhead can never verify an unknown position or vice versa.
    private boolean visible(Matcher mark){
        if(mark.group(1)==null)return clip.position<0;
        return clip.position>=0&&Integer.parseInt(mark.group(1))*60+Integer.parseInt(mark.group(2))<=clip.position/1000;
    }

    private int rank(Backlog.Entry e,String title){
        int score=0;
        for(String term:terms){
            if(title.contains(term))score+=8;
            if(e.question.contains(term)||e.answer.contains(term))score+=4;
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
        String last="",source="";
        Matcher mark=STAMP.matcher("");
        for(int i=rows.size()-1;i>=0;i--){
            if((i&63)==0&&stopped.getAsBoolean())return new ArrayList<>();
            Backlog.Entry e=rows.get(i);
            if(e.answer.isEmpty()||aside&&!e.question.isEmpty())continue;
            boolean same=e.seen.startsWith(here);
            if(same&&recent.size()==limit&&(!joke||previous))continue;
            if(!same&&(!cross||i>=boundary||!e.seen.startsWith(last)))continue;
            if(!mark.reset(e.seen).matches())continue;
            if(same){
                if(!visible(mark))continue;
                if(recent.size()<limit)recent.add(i);
                if(!cross&&!joke&&recent.size()==limit)break;
                if(!joke||previous)continue;
            }else{
                if(mark.group(1)==null||!earlier(mark.group(3)))continue;
                if(previous&&last.isEmpty())last=e.seen.substring(0,here.length());
            }
            int score=rank(e,mark.group(3));
            if(joke&&score==0)continue;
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
        if(next>=0)selected.put(next,round(rows.get(next)));
        // Keep the recalled pair even with a frame and long recent turns. Use the
        // same prompt budget as PocketAgent so its final trim won't remove it.
        for(int i:recent){
            if(selected.size()>=limit)break;
            if(selected.containsKey(i))continue;
            selected.put(i,round(rows.get(i)));
            if(best>=0){
                List<DialogueContext.Round> bounded=new ArrayList<>(selected.values());
                DialogueContext.bound(bounded,screen,aside);
                if(bounded.size()<selected.size())selected.remove(i);
            }
        }
        return new ArrayList<>(selected.values());
    }
}
