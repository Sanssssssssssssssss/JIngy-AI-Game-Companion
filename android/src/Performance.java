package cn.xiaojing.duo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Per-line suggestions. Only validated IDs, clause offsets and moods reach the stage. */
final class Performance {
    static final Performance AUTO=new Performance(0,2,new JSONArray());
    // Stable wire IDs. Reuse a motion across compatible feelings without exposing assets or clocks.
    private static final String[][] ACTIONS={null,
        {"点头","倾听"},{"歪头","思考"},{"会意","讲解"},{"躲笑","吐槽"},
        {"靠近","关心"},{"雀跃","开心"},{"一愣","惊讶"},
        {"凑近听","倾听/关心/讲解"},{"侧头打量","思考/惊讶/吐槽"},
        {"忍笑抖肩","开心/吐槽"},{"顿住回看","惊讶/讲解/思考"},
        {"捂嘴偷乐","吐槽/开心"},{"装正经","吐槽"},{"心虚躲闪","吐槽"},
        {"自己认栽","吐槽"},{"无语扶额","吐槽"},{"笑着鼓掌","开心/吐槽"}
    };
    static final String PROMPT=prompt();
    private static String prompt(){
        StringBuilder s=new StringBuilder("\nmood 是小鲸开口的语气。分清剧中人、观众和朋友，别照搬引文的情绪。揣测动机用思考，确认事实用讲解。cue 按笑点或语气只选一个，平常或安静填0。别替别人认输，也别在朋友失落时笑。");
        for(int i=1;i<ACTIONS.length;i++)s.append(i).append(ACTIONS[i][0]).append('(').append(ACTIONS[i][1]).append(") ");
        return s+"intensity 必填：1轻声或陪伴，2自然，3情绪强烈。"
            +"先想好这句怎么说。前半句在听、回想或犹豫，后半句才下结论、打趣或安慰时，mood 只写开头，beats 标出后半句的神态。例如先想再笑：思考→[{\"word\":\"结果\",\"mood\":\"吐槽\"}]。用你台词里紧跟标点、引文外、唯一的开头1到12字。最多两处。短句、同一神态就填 []，不为动作加词。";
    }
    final int cue,intensity;
    final JSONArray beats;
    private Performance(int cue,int intensity,JSONArray beats){
        this.cue=cue;this.intensity=intensity;this.beats=beats;
    }
    private static int number(JSONObject o,String key,int fallback){
        Object value=o.opt(key);
        if(!(value instanceof Number))return fallback;
        Number n=(Number)value;
        return n.doubleValue()==n.intValue()?n.intValue():fallback;
    }
    static String voice(JSONObject raw){
        String name=raw.optString("mood","");
        if(mood(name))return name;
        int cue=number(raw,"cue",0);
        if(cue>0&&cue<ACTIONS.length&&(name.isEmpty()||ACTIONS[cue][0].equals(name)))
            return ACTIONS[cue][1].split("/",2)[0];
        return "倾听";
    }
    private static boolean mood(String name){
        for(int i=1;i<=7;i++)if(ACTIONS[i][1].equals(name))return true;
        return false;
    }
    private static final Pattern QUOTE=Pattern.compile("「[^」]*」|“[^”]*”|『[^』]*』|‘[^’]*’|\"[^\"]*\"");
    // Preserve the DOM's UTF-16 offsets. Quoted text cannot open a new beat.
    private static String unquoted(String line){
        Matcher m=QUOTE.matcher(line);
        StringBuilder text=new StringBuilder(line);
        while(m.find())for(int i=m.start();i<m.end();i++)text.setCharAt(i,' ');
        return text.toString();
    }
    private static boolean spoken(String text,int start,int end){
        for(int i=start;i<end;i+=Character.charCount(text.codePointAt(i)))
            if(Character.isLetterOrDigit(text.codePointAt(i)))return true;
        return false;
    }
    static Performance parse(JSONObject raw,String line,String head) throws JSONException {
        if(!mood(head))return AUTO;
        int cue=number(raw,"cue",0),level=number(raw,"intensity",2);
        if(cue<1||cue>=ACTIONS.length||!ACTIONS[cue][1].contains(head))cue=0;
        if(level<1||level>3)level=2;
        JSONArray hints=raw.optJSONArray("beats"),steps=new JSONArray();
        // Count offsets in UTF-16 just like DOM ranges. No guesswork on repeated words.
        if(hints!=null&&hints.length()>0&&hints.length()<=2){
            String text=unquoted(line);
            // Treat exactly two em dashes as a pause without changing anchor offsets.
            String pauses=text.contains("——")?text.replaceAll("(?<!—)——(?!—)","……"):text;
            int last=0;
            String prior=head;
            for(int i=0;i<hints.length();i++){
                JSONObject b=hints.optJSONObject(i);
                if(b==null||b.length()!=2)break;
                String next=b.optString("mood","");
                Object word=b.opt("word");
                int at=number(b,"at",-1);
                if(word instanceof String){
                    String anchor=(String)word;
                    at=line.indexOf(anchor);
                    if(anchor.isEmpty()||anchor.codePointCount(0,anchor.length())>12||
                       at!=line.lastIndexOf(anchor)||!text.startsWith(anchor,at))break;
                }
                if(!mood(next)||next.equals(prior)||at<=last||at>=text.length()||
                   "，。！？…；,!?;".indexOf(pauses.charAt(at-1))<0||
                   !Character.isLetterOrDigit(text.codePointAt(at))||!spoken(text,last,at))break;
                steps.put(new JSONObject().put("at",at).put("mood",next));
                prior=next;last=at;
            }
            if(steps.length()!=hints.length())steps=new JSONArray();
        }
        return cue==0&&level==2&&steps.length()==0?AUTO:new Performance(cue,level,steps);
    }
}
