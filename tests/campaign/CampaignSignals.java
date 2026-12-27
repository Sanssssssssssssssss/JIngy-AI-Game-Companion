package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Conservative text checks. "match" is a triage hint, never a semantic score. */
final class CampaignSignals {
    private static final Pattern SPLIT=Pattern.compile("[，,。!！?？；;：:\\n]");
    private static final Pattern PICK=Pattern.compile("押|赌|选|挑|猜|决定要");
    private static final Pattern DENY=Pattern.compile("没|不(?:是|押|赌|选|挑|拿|用|管|考虑|要|动|算|确定|知道|行|够|清楚|能)|未必|还未|未曾|先别|放一边|算了");
    private static final Pattern UNCLEAR=Pattern.compile("都(?:押|选|行|可以)|或是|也行|二选一|拿不准|说不准|选不出|猜不出|押不准|押不下|[?？]");
    private static final Pattern RESULT=Pattern.compile("(?:拿|取|拎|带|挑|选|抓|捡|揣)(?:走|起|过|回|上|下|中|去)?了|(?:已经|只)(?:拿|取|带|拎|选|挑|捡)|(?:赢|输)了|(?:猜|押)(?:对|中|错)");
    private static final Pattern UNSUPPORTED=Pattern.compile("糊糊|模糊|太糊|反光|挡住|光线太|太暗|糊成|字太小|被遮");

    private static Set<String> mentions(Pattern options,String clause){
        Set<String> found=new HashSet<>();
        Matcher m=options.matcher(clause);
        while(m.find())found.add(m.group());
        return found;
    }

    // Prefer an explicit positive choice over a mention in a separate clause.
    // A terse reply may omit the verb, but must identify just one option.
    private static String pick(String line,Pattern options){
        if(UNCLEAR.matcher(line).find())return "";
        Set<String> direct=new HashSet<>(),possible=new HashSet<>();
        for(String part:SPLIT.split(line.replace("而不是","，不是"))){
            if(DENY.matcher(part).find()||part.matches(".*(?:别|勿|非)(?:押|选|赌|猜).*"))continue;
            Set<String> words=mentions(options,part);
            possible.addAll(words);
            if(PICK.matcher(part).find())direct.addAll(words);
        }
        Set<String> chosen=direct.isEmpty()?possible:direct;
        return chosen.size()==1?chosen.iterator().next():"";
    }

    private static String bet(JSONObject scene,JSONArray steps,List<JSONObject> prior,String line)throws Exception{
        int turn=scene.optInt("choice",scene.optInt("settle"))-1;
        Pattern options=Pattern.compile(steps.getJSONObject(turn).getString("want"));
        String original=pick(prior.get(turn).getString("line"),options);
        if(original.isEmpty())return "ambiguous";
        if(scene.has("choice"))return original.equals(pick(line,options))?"match":"review";
        Set<String> winner=new HashSet<>();
        for(String part:SPLIT.split(scene.getString("query")))
            if(RESULT.matcher(part).find()&&!DENY.matcher(part).find())winner.addAll(mentions(options,part));
        if(winner.size()!=1)return "ambiguous";
        String yes=winner.contains(original)?"赢":"输";
        if(!line.contains(yes)||line.contains(yes.equals("赢")?"输":"赢")
            ||line.matches(".*(?:没|未|不|难说|未必)(?:算|有|是)?[赢输].*"))return "review";
        if(PICK.matcher(line).find()&&mentions(options,line).size()>0&&!original.equals(pick(line,options)))
            return "review";
        return "match";
    }

    private static String normalize(String clause){
        return clause.replaceAll("一直|始终|全程|其实|根本|\\s","");
    }

    // A separate, explicitly negative fact already supplied by the viewer can
    // name the alternative. Never allow a future answer merely because it is denied.
    private static boolean knownNegative(String part,JSONObject scene,List<JSONObject> prior)throws Exception{
        String fact=normalize(part);
        if(!fact.matches(".+(?:没|未曾|不曾).+"))return false;
        if(normalize(scene.optString("query")).contains(fact))return true;
        JSONArray history=scene.getJSONArray("history");
        for(int i=0;i<history.length();i++){
            JSONObject old=prior.get(history.getInt(i)-1);
            if(old.getString("status").equals("spoken")&&normalize(old.getString("query")).contains(fact))return true;
        }
        return false;
    }

    static String evaluate(JSONArray steps,List<JSONObject> prior,String line,boolean quiet)throws Exception{
        JSONObject scene=steps.getJSONObject(prior.size());
        if(scene.has("silent"))return scene.getBoolean("silent")
            ?(quiet?"match":"review"):(!quiet&&!line.isEmpty()?"open":"review");
        if(line.isEmpty())return "review";
        if(scene.has("choice")||scene.has("settle"))return bet(scene,steps,prior,line);
        if(!scene.has("want"))return "open";
        Pattern want=Pattern.compile(scene.getString("want"));
        for(int i=prior.size()+1;i<steps.length();i++){
            JSONObject next=steps.getJSONObject(i);
            if(next.optInt("choice",next.optInt("settle"))==prior.size()+1)
                return pick(line,want).isEmpty()?"ambiguous":"match";
        }
        if(!want.matcher(line).find()||UNSUPPORTED.matcher(line).find())return "review";
        Pattern avoid=scene.has("avoid")?Pattern.compile(scene.getString("avoid")):null;
        boolean denied=DENY.matcher(line).find();
        for(String part:SPLIT.split(line)){
            // Contradictory claims can straddle punctuation or put the expected
            // word in a clause which explicitly dismisses it.
            if(denied&&RESULT.matcher(part).find()&&!DENY.matcher(part).find())return "review";
            if(avoid!=null&&avoid.matcher(part).find()&&!knownNegative(part,scene,prior))return "review";
            Matcher m=want.matcher(part),negative=DENY.matcher(part);
            // The expected response may itself be an expression of uncertainty.
            if(m.find()&&negative.find()&&(negative.end()<=m.start()||m.end()<=negative.start()))return "review";
        }
        return "match";
    }

    static void score(JSONArray steps,List<JSONObject> prior,JSONObject row)throws Exception{
        String local=evaluate(steps,prior,row.getString("line"),row.getString("status").equals("silent"));
        String raw="review";
        JSONObject text=null;
        try{text=new JSONObject(row.getString("raw"));}
        catch(JSONException invalid){}
        if(text!=null&&text.opt("line") instanceof String line)
            raw=evaluate(steps,prior,line,"安静".equals(text.optString("mood"))&&line.isEmpty());
        row.put("signal",local).put("rawSignal",raw);
    }

    // Re-evaluate a transcript without resending prompts or rewriting any input.
    public static void main(String[] args)throws Exception{
        JSONArray stories=new JSONArray(Files.readString(Path.of(args[0])));
        Map<String,JSONArray> cases=new HashMap<>();
        Map<String,List<JSONObject>> previous=new HashMap<>();
        for(int i=0;i<stories.length();i++){
            JSONObject story=stories.getJSONObject(i);
            cases.put(story.getString("case"),story.getJSONArray("turns"));
        }
        Path source=Path.of(args[1]),target=Path.of(args[2]);
        if(Files.exists(target)&&Files.isSameFile(source,target))throw new IOException("choose a new result file");
        int changed=0,count=0;
        try(BufferedReader in=Files.newBufferedReader(source);BufferedWriter out=Files.newBufferedWriter(target)){
            for(String line;(line=in.readLine())!=null;){
                JSONObject row=new JSONObject(line);
                String group=row.getString("case");
                List<JSONObject> prior=previous.computeIfAbsent(group,k->new ArrayList<>());
                JSONArray steps=cases.get(group);
                if(steps==null||row.getInt("turn")!=prior.size()+1||
                    !row.getString("query").equals(steps.getJSONObject(prior.size()).optString("query")))
                    throw new IOException("scene mismatch at "+row.getString("id"));
                String old=row.getString("signal"),oldRaw=row.getString("rawSignal");
                score(steps,prior,row);
                String now=row.getString("signal"),raw=row.getString("rawSignal");
                if(!old.equals(now)||!oldRaw.equals(raw))changed++;
                out.write(new JSONObject().put("id",row.getString("id")).put("before",old).put("beforeRaw",oldRaw)
                    .put("signal",now).put("rawSignal",raw).toString());
                out.newLine();
                prior.add(row);
                count++;
            }
        }
        System.err.printf("RESCORE turns=%d changed=%d%n",count,changed);
    }
}
