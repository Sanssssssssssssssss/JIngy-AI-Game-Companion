package cn.xiaojing.duo;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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

    // A player turn has two kinds of neighbours. Keep the adjacent frame,
    // and look through intervening observations to the next exchange. Only
    // player hits walk a gap, so we visit each gap at most once per direction.
    private static int neighbours(List<Backlog.Entry> history,WatchMemory here,int[] score,int hit,int[] out){
        Backlog.Entry center=history.get(hit);
        int count=1;
        for(int step=1;step>=-1;step-=2){
            for(int i=hit+step;i>=0&&i<score.length&&score[i]>=0;i+=step){
                Backlog.Entry e=history.get(i);
                if(e.id!=center.id+(i-hit)||here!=null&&!e.seen.regionMatches(0,center.seen,0,here.prefix.length()))break;
                if(i==hit+step||!e.question.isEmpty())out[count++]=i;
                if(center.question.isEmpty()||!e.question.isEmpty())break;
            }
        }
        return count;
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
        DateTimeFormatter clock=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm",Locale.ROOT).withZone(ZoneId.systemDefault());
        int[] window=new int[5];
        for(int hit:matches){
            if(room<32)break;
            window[0]=hit;
            int count=phrase.isEmpty()?1:neighbours(history,here,score,hit,window);
            for(int j=0;j<count;j++){
                int i=window[j];
                if(rows[i]!=null)continue;
                Backlog.Entry e=history.get(i);
                String label=phrase.isEmpty()?"":score[i]==0?"【相邻】":score[i]>pairs.size()?"【命中】":"【近似】";
                String source=here!=null&&!e.seen.startsWith(here.prefix)?"【其他片段】":"";
                String line=label+source+"["+clock.format(Instant.ofEpochMilli(e.time))+"] "+evidence(e)+"\n";
                if(line.length()>room){
                    if(i==hit)break;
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

    // Match AIRI history roles inside the tool result. A recalled line is
    // evidence, never a fresh user instruction or a new assistant turn.
    private static String evidence(Backlog.Entry e){
        try{
            org.json.JSONObject record=new org.json.JSONObject();
            if(!e.seen.isEmpty())record.put("上屏",e.seen);
            org.json.JSONArray messages=new org.json.JSONArray();
            if(!e.question.isEmpty())messages.put(new org.json.JSONObject()
                .put("role","user").put("content",e.question));
            if(!e.answer.isEmpty())messages.put(new org.json.JSONObject()
                .put("role","assistant").put("content",e.answer).put("mood",e.mood));
            if(messages.length()>0)record.put("messages",messages);
            return record.toString();
        }catch(org.json.JSONException impossible){throw new AssertionError(impossible);}
    }

    boolean atPlayhead(String stamp){
        if(stamp==null||!stamp.startsWith(prefix))return false;
        Matcher mark=STAMP.matcher(stamp);
        return mark.matches()&&visible(mark);
    }
    private static final Pattern QUOTED=Pattern.compile("「([^」]+)」|“([^”]+)”|\"([^\"]+)\"");
    // Match a delivered line to public text on the same playback clock.
    // Only a literal match is reported. It says nothing about intent.
    static org.json.JSONObject quotation(WatchMoment clip,org.json.JSONArray history)throws org.json.JSONException{
        if(clip.priorQuotes.isEmpty()||history.length()==0)return null;
        String[] prior=clip.priorQuotes.split("\n");
        org.json.JSONObject nearest=null;
        long sourceTime=-1,spokenAt=Long.MAX_VALUE;
        for(int i=history.length()-1;i>=0;i--){
            org.json.JSONArray pair=history.getJSONArray(i);
            String stamp=pair.getString(3);
            if(!stamp.startsWith(clip.key+"·")||pair.getString(1).isEmpty())continue;
            Matcher mark=STAMP.matcher(stamp);
            if(!mark.matches()||mark.group(1)==null)continue;
            long position=millis(mark);
            if(position>clip.position||position<sourceTime||position>spokenAt)continue;
            String said=pair.getString(2);
            // A speaker can quote a line and add a comment. Match the whole
            // quoted clause; a shared word inside the comment isn't evidence.
            String first=said.split("——|[。！？](?=.)",2)[0].trim();
            Matcher quoted=QUOTED.matcher(said);
            if(quoted.find())first=quoted.group();
            first=first.replaceFirst("^[「“\"]","").replaceFirst("[」”\"。！？.!?]+$","").trim();
            if(first.isEmpty())continue;
            String literal=" "+org.json.JSONObject.quote(first);
            String exact=" "+org.json.JSONObject.quote(said);
            for(int j=prior.length-1;j>=0;j--){
                String item=prior[j];
                int at=item.indexOf("ms ");
                if(at<=0||!(item.endsWith(literal)||item.endsWith(exact)))continue;
                long time;
                try{time=Long.parseLong(item.substring(0,at));}catch(NumberFormatException invalid){continue;}
                if(time<0||time>position)continue;
                // A later explanation can quote another comment from the
                // same instant. Associate that instant with its first reading.
                if(nearest!=null&&time!=sourceTime)continue;
                sourceTime=time;
                spokenAt=position;
                org.json.JSONObject quote=new org.json.JSONObject().put("当时提问",pair.getString(1))
                    .put("台词",said).put("观众原文",item)
                    .put("小鲸复述",item.endsWith(exact)?said:first);
                String clock=mark.group(1)+":"+mark.group(2)+(mark.group(3)==null?"":"."+mark.group(3))+" ";
                for(String note:clip.notes.split("\n"))
                    if(note.startsWith(clock))quote.put("当时画面",note);
                nearest=quote;
                break;
            }
        }
        return nearest;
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
