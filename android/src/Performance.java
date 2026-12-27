package cn.xiaojing.duo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Per-line suggestions. Only validated IDs, clause offsets and moods reach the stage. */
final class Performance {
    static final Performance AUTO=new Performance(0,2,new JSONArray());
    // Stable wire IDs. Reuse a motion across compatible feelings without exposing assets or clocks.
    private static final String[][] ACTIONS={null,
        {"点头","倾听"},{"歪头","思考"},{"会意","讲解"},{"躲笑","吐槽"},
        {"靠近","关心"},{"雀跃","开心"},{"一愣","惊讶"},
        {"凑近听","倾听/关心/讲解"},{"侧头打量","思考/惊讶/吐槽"},
        {"忍笑抖肩","开心/吐槽"},{"顿住回看","惊讶/讲解/思考"}
    };
    static final String PROMPT=prompt();
    private static String prompt(){
        StringBuilder s=new StringBuilder("\nmood 是开口时的心情。cue 按意图选一次动作，平常聊天或安静填0。");
        for(int i=1;i<ACTIONS.length;i++)s.append(i).append(ACTIONS[i][0]).append('(').append(ACTIONS[i][1]).append(") ");
        return s+"intensity 必填：1轻声或陪伴，2自然，3情绪强烈。"
            +"一句里发生转折时，mood 留给前半句，把后续心情写入 beats。没有转折填 []，最多两次，格式 [{\"word\":\"后半句开头原字\",\"mood\":\"新心情\"}]。word 须紧跟标点，能唯一定位。"
            +"按实际语境选择，不为表演加长台词，动作不念出来。";
    }
    final int cue,intensity;
    final JSONArray beats;
    private Performance(int cue,int intensity,JSONArray beats){
        this.cue=cue;this.intensity=intensity;this.beats=beats;
    }
    private static int number(JSONObject o,String key,int fallback){
        Object value=o.opt(key);
        return value instanceof Integer?(Integer)value:fallback;
    }
    private static boolean mood(String name){
        for(int i=1;i<=7;i++)if(ACTIONS[i][1].equals(name))return true;
        return false;
    }
    static Performance parse(JSONObject raw,String line,String head) throws JSONException {
        int cue=number(raw,"cue",0),level=number(raw,"intensity",2);
        if(cue<1||cue>=ACTIONS.length||!mood(head)||!ACTIONS[cue][1].contains(head))cue=0;
        if(level<1||level>3)level=2;
        JSONArray hints=raw.optJSONArray("beats"),steps=new JSONArray();
        // Count offsets in UTF-16 just like DOM ranges. No guesswork on repeated words.
        if(hints!=null&&hints.length()<=2){
            int last=0;
            String prior=head;
            for(int i=0;i<hints.length();i++){
                JSONObject b=hints.optJSONObject(i);
                if(b==null)break;
                String next=b.optString("mood","");
                Object word=b.opt("word");
                int at=number(b,"at",-1);
                if(word instanceof String){
                    String anchor=(String)word;
                    at=line.indexOf(anchor);
                    if(anchor.isEmpty()||anchor.length()>12||at!=line.lastIndexOf(anchor))break;
                }
                if(!mood(next)||next.equals(prior)||at<=last||at>=line.length()||
                   "，。！？…；,!?;".indexOf(line.charAt(at-1))<0||
                   !Character.isLetterOrDigit(line.codePointAt(at)))break;
                steps.put(new JSONObject().put("at",at).put("mood",next));
                prior=next;last=at;
            }
            if(steps.length()!=hints.length())steps=new JSONArray();
        }
        return cue==0&&level==2&&steps.length()==0?AUTO:new Performance(cue,level,steps);
    }
}
