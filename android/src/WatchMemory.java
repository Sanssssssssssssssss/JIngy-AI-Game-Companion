package cn.xiaojing.duo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Same media item and playback clock. The agent chooses what is relevant. */
final class WatchMemory {
    private static final Pattern STAMP=Pattern.compile("[A-Za-z]{12}·(?:([0-9]{2,5}):([0-5][0-9])(?:\\.([0-9]{3}))?|[?]) ·(.+)");
    private final WatchMoment clip;
    private final String prefix;
    WatchMemory(WatchMoment clip){this.clip=clip;prefix=clip.key+"·";}

    // Older viewing notes had no author. Keep those available to the player
    // only. A new observation made during playback carries its own label.
    private static final String PLAYER_NOTE=" ·小鲸记下 ";
    static String note(WatchMoment clip,boolean ambient,String line){
        if(clip==null)return PLAYER_NOTE+line;
        return clip.stamp()+(ambient?" ·上屏观察 ":PLAYER_NOTE)+line;
    }
    static boolean publicObservation(Backlog.Entry e,WatchMemory here){
        return e.question.isEmpty()&&(here==null||!e.answer.isEmpty()||!e.seen.contains(PLAYER_NOTE));
    }

    // Start with rows visible to this request. Neighbours obey exactly the
    // same scope, including ambient privacy and rewinding within one second.
    private boolean available(Backlog.Entry e){
        return e.seen.startsWith(prefix)?atPlayhead(e.seen):STAMP.matcher(e.seen).matches();
    }
    // No dictionary of names or intents. A full phrase outranks all partial
    // matches. Overlapping character pairs let natural questions find Chinese
    // evidence without requiring spaces or a language-specific tokenizer.
    static String search(List<Backlog.Entry> history,WatchMoment clip,String query,boolean ambient){
        WatchMemory here=clip==null?null:new WatchMemory(clip);
        String phrase=query.trim().toLowerCase(Locale.ROOT);
        String[] terms=phrase.split("[、,，\\s]+");
        Set<String> pairs=new LinkedHashSet<>();
        for(String word:terms){
            for(int i=1;i<word.length();i++){
                if(Character.isLetterOrDigit(word.charAt(i-1))&&Character.isLetterOrDigit(word.charAt(i)))
                    pairs.add(word.substring(i-1,i+1));
            }
        }
        int n=history.size(),available=0;
        int[] score=new int[n];
        List<Integer> matches=new ArrayList<>();
        for(int i=n-1;i>=0;i--){
            Backlog.Entry e=history.get(i);
            if(ambient&&!publicObservation(e,here)||here!=null&&!here.available(e)){
                score[i]=-1;continue;
            }
            available++;
            if(phrase.isEmpty()){matches.add(i);continue;}
            String text=here==null?e.seen:e.seen.substring(here.prefix.length());
            String value=(e.question+"\n"+e.answer+"\n"+text).toLowerCase(Locale.ROOT);
            for(String word:terms)if(!word.isEmpty()&&value.contains(word))score[i]+=pairs.size()+1;
            for(String pair:pairs)if(value.contains(pair))score[i]++;
            if(score[i]>0)matches.add(i);
        }
        // Allocate room by relevance, ties newest first. Return the selected
        // turns in delivery order, keeping corrections after their originals.
        if(!phrase.isEmpty())matches.sort((a,b)->Integer.compare(score[b],score[a]));
        String[] rows=new String[n];
        int room=12000;
        int[] offsets=phrase.isEmpty()?new int[]{0}:new int[]{0,-1,1};
        for(int hit:matches){
            if(room<32)break;
            Backlog.Entry center=history.get(hit);
            for(int offset:offsets){
                int i=hit+offset;
                if(i<0||i>=n||score[i]<0||rows[i]!=null)continue;
                Backlog.Entry e=history.get(i);
                if(e.id!=center.id+offset||here!=null&&!e.seen.regionMatches(0,center.seen,0,here.prefix.length()))continue;
                String label=phrase.isEmpty()?"":score[i]==0?"【相邻】":score[i]>pairs.size()?"【命中】":"【近似】";
                String line=label+e.time+" 上屏 "+e.seen+" 玩家 "+e.question+" 小鲸 "+e.answer+"\n";
                if(line.length()>room){
                    if(offset==0)break;
                    continue;
                }
                rows[i]=line;room-=line.length();
            }
        }
        StringBuilder result=new StringBuilder();
        for(String row:rows)if(row!=null)result.append(row);
        if(available==0)return "当前范围可读取的历史共 0 条，换关键词也没有更多记录。";
        return result.length()==0?"检索了 "+available+" 条记录，没找到匹配项。可用短词或空查询。":result.toString();
    }

    boolean atPlayhead(String stamp){
        if(stamp==null||!stamp.startsWith(prefix))return false;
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
}
