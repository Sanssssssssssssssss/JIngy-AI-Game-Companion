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
        {"凑近听","倾听/关心/讲解"},{"侧头打量","思考/惊讶/吐槽/开心"},
        {"忍笑抖肩","开心/吐槽"},{"顿住回看","惊讶/讲解/思考"},
        {"捂嘴偷乐","吐槽/开心"},{"装正经","吐槽/开心"},{"心虚躲闪","吐槽"},
        {"自己认栽","吐槽"},{"无语扶额","吐槽"},{"笑着鼓掌","开心/吐槽"}
    };
    static final String PROMPT=prompt();
    private static String prompt(){
        StringBuilder s=new StringBuilder("开口时的表情 mood 和小动作 cue 同行选，动作也可留给舞台（0）。intensity 选1轻声、2自然、3强烈。");
        for(int i=1;i<=7;i++){
            String mood=ACTIONS[i][1];
            s.append('\n').append(mood);
            for(int j=1;j<ACTIONS.length;j++)
                if(ACTIONS[j][1].contains(mood))s.append(' ').append(j).append(ACTIONS[j][0]);
        }
        return s+"\n话锋转了可给 beats 换个 mood，动作 cue 可选。也可以保持 mood，只换一个动作。word 取后半句紧跟标点、引文外、只出现一次的开头1到12字。"
            +"\n最终回复只给一个 JSON。有画面先写 seen，给自己记下换镜头就看不到的细节。再写 line，只有它会念给朋友听。他想自己试时，线索全藏进 seen，嘴上应一声就好。日常一句短话，攻略和朗读按需展开。格式示意"
            +"{\"line\":\"我都替他捏了把汗，原来门是往外推的。\",\"mood\":\"关心\",\"cue\":5,\"intensity\":2,\"beats\":[{\"word\":\"原来\",\"mood\":\"吐槽\",\"cue\":16}]}。";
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
    private static int action(JSONObject raw,String pose){
        int id=number(raw,"cue",0);
        return id>0&&id<ACTIONS.length&&ACTIONS[id][1].contains(pose)?id:0;
    }
    static Performance parse(JSONObject raw,String line,String head) throws JSONException {
        if(!mood(head))return AUTO;
        int cue=action(raw,head),level=number(raw,"intensity",2);
        if(level<1||level>3)level=2;
        JSONArray hints=raw.optJSONArray("beats"),steps=new JSONArray();
        // Count offsets in UTF-16 just like DOM ranges. No guesswork on repeated words.
        if(hints!=null&&hints.length()>0&&hints.length()<=2){
            String text=unquoted(line);
            // Treat exactly two em dashes as a pause without changing anchor offsets.
            String pauses=text.contains("——")?text.replaceAll("(?<!—)——(?!—)","……"):text;
            int last=0,priorMotion=cue;
            String prior=head;
            for(int i=0;i<hints.length();i++){
                JSONObject b=hints.optJSONObject(i);
                if(b==null||b.length()!=(b.has("cue")?3:2))break;
                String next=b.optString("mood","");
                Object word=b.opt("word");
                int at=number(b,"at",-1);
                if(word instanceof String){
                    String anchor=(String)word;
                    at=line.indexOf(anchor);
                    if(anchor.isEmpty()||anchor.codePointCount(0,anchor.length())>12||
                       at!=line.lastIndexOf(anchor)||!text.startsWith(anchor,at))break;
                }
                if(!mood(next)||at<=last||at>=text.length()||
                   "，。！？…；,!?;".indexOf(pauses.charAt(at-1))<0||
                   !Character.isLetterOrDigit(text.codePointAt(at))||!spoken(text,last,at))break;
                JSONObject step=new JSONObject().put("at",at).put("mood",next);
                int motion=action(b,next);
                if(next.equals(prior)&&(motion==0||motion==priorMotion))break;
                if(motion!=0)step.put("cue",motion);
                steps.put(step);
                prior=next;priorMotion=motion;last=at;
            }
            if(steps.length()!=hints.length())steps=new JSONArray();
        }
        return cue==0&&level==2&&steps.length()==0?AUTO:new Performance(cue,level,steps);
    }
}
