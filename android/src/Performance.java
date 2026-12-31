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
    private static final String ACTION_GUIDE=actions();
    private static String actions(){
        StringBuilder s=new StringBuilder("开口的 mood 用下面每行开头的两个字，单个小动作 cue 可从同行选，0 留给舞台。intensity 选1轻声、2自然、3强烈。");
        for(int i=1;i<=7;i++){
            String mood=ACTIONS[i][1];
            s.append('\n').append(mood);
            for(int j=1;j<ACTIONS.length;j++)
                if(ACTIONS[j][1].contains(mood))s.append(' ').append(j).append(ACTIONS[j][0]);
        }
        return s.toString();
    }
    static final String OBSERVE=ACTION_GUIDE+
        "\n这次只收到上屏观察。回一个 JSON，先写 seen，给下一镜的自己留住眼前事实。line 是真要说出口的那半句，留空就能陪着看。";
    static final String PROMPT=ACTION_GUIDE+"\n话锋转了可给 beats 换个 mood，动作 cue 可选。也可以保持 mood，只换一个动作。word 取后半句紧跟标点、引文外、只出现一次的开头1到12字。"
            +"\n最终回复只给一个 JSON。有画面先写 seen，给自己记下换镜头就看不到的细节。再写 line，只有它会念给朋友听。他想自己试时，线索全藏进 seen，嘴上应一声就好。日常一句短话，攻略和朗读按需展开。"
            +"比如 {\"line\":\"等会儿……你刚才是不是故意的？\",\"mood\":\"吐槽\",\"routine\":\"被我逮到\",\"intensity\":2}。也可自己分拍，如 \"beats\":[{\"word\":\"你刚才\",\"mood\":\"惊讶\",\"cue\":7}]。";
    final int cue,intensity;
    final JSONArray beats;
    final JSONObject routine;
    private Performance(int cue,int intensity,JSONArray beats){
        this(cue,intensity,beats,null);
    }
    private Performance(int cue,int intensity,JSONArray beats,JSONObject routine){
        this.cue=cue;this.intensity=intensity;this.beats=beats;this.routine=routine;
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
        if(cue>0&&cue<ACTIONS.length)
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
    // AIRI expands the chosen name from the local catalogue. Pass only known
    // motion slots over the WebView bridge, never the provider's raw object.
    private static JSONObject routine(JSONObject data) throws JSONException {
        if(data==null)return null;
        String name=data.optString("name","");
        JSONArray ids=data.optJSONArray("steps");
        if(!name.matches("[一-龥]{1,12}")||ids==null||ids.length()<2||ids.length()>4)return null;
        for(int i=0;i<ids.length();i++){
            Object slot=ids.opt(i);
            if(!(slot instanceof Integer)||(int)slot<1||(int)slot>=ACTIONS.length)return null;
        }
        return new JSONObject().put("name",name).put("steps",ids);
    }
    static Performance parse(JSONObject raw,String line,String head) throws JSONException {
        if(!mood(head))return AUTO;
        int cue=action(raw,head),level=number(raw,"intensity",2);
        if(level<1||level>3)level=2;
        JSONObject sequence=routine(raw.optJSONObject("routine"));
        if(sequence!=null)return new Performance(0,level,new JSONArray(),sequence);
        if(line.isEmpty()&&cue>0){
            JSONObject single=new JSONObject().put("name",ACTIONS[cue][0]).put("steps",new JSONArray().put(cue));
            return new Performance(cue,level,new JSONArray(),single);
        }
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
