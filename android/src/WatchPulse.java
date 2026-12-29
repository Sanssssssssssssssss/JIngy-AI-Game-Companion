package cn.xiaojing.duo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Pattern;

/** One public danmaku pool. Build on the feed worker, query at a media timestamp. */
final class WatchPulse {
    private static final long WINDOW=3000, HISTORY=24000, LIFE=2200;
    // The shortest nonempty <d p="0,1">x</d> takes 16 bytes. This ceiling
    // accommodates every possible row in the decoded feed, even on a long video.
    static final int MAX_XML=2*1024*1024;
    private static final int LIMIT=MAX_XML/16;
    private static final Pattern EXTRAS=Pattern.compile("[^\\p{L}]+");
    private static final Pattern STRETCH=Pattern.compile("(.)\\1+");
    private static final Pattern CHANT=Pattern.compile("^(.{2,}?)\\1+$");
    private static final Pattern FILLER=Pattern.compile("^[哈啊噗嘿哇]+|[哈啊呀啦哇哦]+$");
    private static final Pattern CHAT=Pattern.compile("打个?卡|签到|报[到道]|前排|路过|^(?:大家好|来了|来啦|早上好|晚上好|第一)"
        +"|^(?:[哈啊哦草哇呜啦嘿嘻呀噗]+|绷不住了?|好家伙|(?:这也)?太[好搞]笑了?吧?|笑[喷疯]了?)$");
    private static final Pattern QUIET=Pattern.compile("泪目|眼泪|泪崩|心疼|难过|难受|心碎|破防|别刀|刀我|好虐|哭了|呜{2,}"
        +"|吓[我人到坏]|好怕|不敢看|太恐怖");
    private static final Pattern LAUGH=Pattern.compile("哈{2,}|笑[喷疯翻岔]|绷不住");
    private static final Pattern TURN=Pattern.compile("居然|竟然|没想到|结果|反倒|反而|合着|却|还得|又把|完.{0,6}还|刚.{1,8}就");
    private static final Pattern CLAUSE=Pattern.compile("[,，。！？!?；;]+");
    private static final Pattern CHANGE=Pattern.compile("^(?:没|不|却|反而|结果)|竟然|直接|一.{1,8}[两二三四五六七八九十]");

    private static String body(String text){
        String letters=EXTRAS.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
        String key=FILLER.matcher(STRETCH.matcher(letters).replaceAll("$1")).replaceAll("");
        return CHANT.matcher(key).replaceFirst("$1");
    }

    // A single line may describe a whole gag. It is never a crowd by itself.
    static boolean punchline(String text){
        if(text.length()<12||QUIET.matcher(text).find())return false;
        String key=body(text);
        if(key.length()<12||CHAT.matcher(key).find())return false;
        if(LAUGH.matcher(text).find()&&TURN.matcher(key).find())return true;
        // In a longer anecdote the outcome can echo an action or a subject
        // from the setup. Do not infer a twist from length or punctuation alone.
        if(key.length()<16)return false;
        String[] clauses=CLAUSE.split(text);
        for(int i=1;i<clauses.length;i++){
            String before=clauses[i-1],after=clauses[i];
            if(before.length()<6||after.length()<6||!CHANGE.matcher(after).find())continue;
            for(int j=0;j+1<before.length();j++){
                if(Character.isLetter(before.charAt(j))&&Character.isLetter(before.charAt(j+1))
                        &&after.contains(before.substring(j,j+2)))return true;
            }
        }
        return false;
    }

    static boolean carriesContext(String text){
        if(text.isEmpty())return false;
        Hit line=new Hit(0,text);
        return line.length>=4&&!line.quiet;
    }
    static final class Hit {
        final long ms;
        final String text;
        private final String key;
        private final int length;
        private final boolean laugh,quiet,support;
        Hit(long ms,String text){
            this.ms=ms;this.text=text;
            laugh=LAUGH.matcher(text).find();quiet=QUIET.matcher(text).find();
            key=body(text);
            length=key.length()>=3&&!CHAT.matcher(key).find()?key.length():0;
            support=length==0&&(laugh||text.indexOf('?')>=0||text.indexOf('？')>=0);
        }
    }
    private ArrayList<Hit> pending=new ArrayList<>();
    private long[] bursts=new long[0],peaks=new long[0],pauses=new long[0];

    // Only already screened text enters here. Short reactions may support a
    // scene but are never promoted into a quote or used as the scene itself.
    void add(long ms,String cleaned){
        if(ms>=0&&!cleaned.isEmpty()&&pending.size()<LIMIT)pending.add(new Hit(ms,cleaned));
    }

    ArrayList<Hit> seal(){
        // Stable order for quotes. Within a millisecond, count observations
        // before supporting reactions without changing the returned order.
        ArrayList<Hit> ordered=pending;
        pending=null;
        ordered.sort(Comparator.comparingLong(hit->hit.ms));
        Hit[] hits=new Hit[ordered.size()];
        for(int start=0;start<hits.length;){
            int end=start+1;
            while(end<hits.length&&ordered.get(end).ms==ordered.get(start).ms)end++;
            int front=start,back=end;
            for(int i=start;i<end;i++){
                Hit hit=ordered.get(i);
                hits[hit.support?--back:front++]=hit;
            }
            start=end;
        }
        HashMap<String,Hit> latest=new HashMap<>();
        long[] warm=new long[hits.length],hot=new long[hits.length],pause=new long[hits.length];
        long anchor=-WINDOW,laughing=-WINDOW;
        int size=0,left=0,base=0,count=0,details=0,reactions=0,w=0,h=0,p=0;
        for(Hit hit:hits){
            if(hit.quiet){pause[p++]=hit.ms;continue;}
            if(p>0&&hit.ms-pause[p-1]<=WINDOW)continue;
            // Laughter and questions can corroborate the latest detail once
            // each. An earlier chorus cannot lend weight to a later scene.
            boolean support=hit.support;
            if(support){
                if(hit.ms-anchor>WINDOW/2||reactions==3)continue;
                reactions|=hit.laugh?1:2;
                if(reactions!=3)continue;
            }else{
                if(hit.key.isEmpty())continue;
                Hit prior=latest.put(hit.key,hit);
                if(prior!=null&&hit.ms-prior.ms<WINDOW+HISTORY)continue;
                // Greetings still establish the usual rate in a busy opening.
                // Only distinct observations can trigger a response.
                hits[size++]=hit;
                if(hit.length==0)continue;
                count++;
                if(hit.length>=4)details++;
                if(hit.length>=5){
                    anchor=hit.ms;reactions=0;
                    if(hit.laugh)laughing=hit.ms;
                }
            }
            // Split a short opening in half so steady chatter has a baseline
            // even in the first few seconds. Both window boundaries advance.
            long window=Math.max(1,Math.min(WINDOW,hit.ms/2));
            long cutoff=hit.ms-window;
            while(left<size&&hits[left].ms<=cutoff){
                int length=hits[left++].length;
                if(length>0)count--;
                if(length>=4)details--;
            }
            while(base<size&&hits[base].ms<=cutoff-HISTORY)base++;
            // A pair of details can suffice if one is already laughing at
            // what happened. Count each reaction type at most once, even
            // during a flood, and reserve peaks for actual observations.
            if(support){
                if(anchor<=cutoff)continue;
            }else if(details<2||count<4&&laughing<=cutoff)continue;
            int signals=count+(support?2:laughing>cutoff?1:0);
            long span=Math.max(1,Math.min(HISTORY,cutoff));
            double usual=(left-base)*(double)window/span;
            if(signals<2.5*usual)continue;
            if(count>=6&&count>=4*usual)hot[h++]=hit.ms;
            else warm[w++]=hit.ms;
        }
        bursts=Arrays.copyOf(warm,w);
        peaks=Arrays.copyOf(hot,h);
        pauses=Arrays.copyOf(pause,p);
        return ordered;
    }

    // No cursor or wall clock. A rewind sees exactly the same earlier evidence.
    private static boolean recent(long[] series,long ms){
        int i=Arrays.binarySearch(series,ms);
        return i>=0||i<-1&&ms-series[-i-2]<=LIFE;
    }
    int at(long positionMs){
        if(recent(pauses,positionMs))return 0;
        return recent(peaks,positionMs)?2:recent(bursts,positionMs)?1:0;
    }
}
