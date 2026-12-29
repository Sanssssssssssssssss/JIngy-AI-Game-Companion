package cn.xiaojing.duo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One preapproved anonymous benchmark conversation. Stdio carries one JSON object per line. */
public final class GuideDialogue {
    private final BufferedReader in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
    private final PrintWriter out=new PrintWriter(new OutputStreamWriter(System.out,StandardCharsets.UTF_8),true);
    private final GuideThread thread=new GuideThread();
    private final boolean offline;

    private GuideDialogue(boolean offline){this.offline=offline;}
    private static long now(){return System.nanoTime()/1_000_000L;}

    private static String compact(String s){
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }

    // Benchmark consent covers public search fields only. Even a syntactically
    // valid plan must not replay the question through a single field or a pair.
    private static boolean publicTerms(GuideAssistant.Plan p){
        String q=compact(p.question);
        if(q.isEmpty())return false;
        for(String term:new String[]{p.game,p.topic,p.english}){
            if(!term.equals(GuideThread.safe(term,64))||compact(term).contains(q))return false;
        }
        return !compact(p.game+p.topic).contains(q)&&!compact(p.game+p.english).contains(q);
    }

    private List<GuideSearch.Hit> research(GuideAssistant.Plan plan){
        if(!offline)return new GuideSearch(plan.game,plan.topic,plan.english).research(3500);
        if(!plan.game.equals("云岛航线"))return Collections.emptyList();
        return Collections.singletonList(new GuideSearch.Hit(
            "去码头找船长，月光罗盘就在船舱里。码头在旧仓库北边。",
            "https://www.gamersky.com/handbook/202001/1.shtml","《云岛航线》月光罗盘位置",1));
    }

    private final class Turn {
        final long start=now();
        final JSONObject result=new JSONObject().put("game","").put("topic","").put("english","")
            .put("urls",new JSONArray()).put("hitCount",0).put("verified",false).put("offline",offline)
            .put("followUp",false).put("planMs",0).put("searchMs",0).put("answerMs",0);
        String phase="input",kind="",proposed="";
        int calls;

        String complete(JSONObject request)throws IOException{
            calls++;
            out.println(new JSONObject().put("request",request));
            String line=in.readLine();
            if(line==null)throw new IOException();
            String content=new JSONObject(line).getString("reply");
            if(content.length()>2048)throw new IOException();
            JSONObject reply=new JSONObject(content);
            if(phase.equals("plan")){
                if(!reply.has("game")&&!reply.has("topic")&&!reply.has("clarify"))throw new IOException();
            }else{
                kind=reply.optString("kind","");
                proposed=reply.optString("line","").trim();
            }
            return content;
        }

        JSONObject done(String status,String answer){
            return result.put("answer",answer).put("status",status).put("ms",now()-start).put("calls",calls);
        }

        JSONObject run(String question){
            try{
                phase="route";
                if(GuideThread.safe(question,240).isEmpty()){
                    thread.clear();
                    return done("filtered","");
                }
                GuideThread.Turn turn=thread.route("",question,now());
                if(turn==null)return done("route_miss","");
                if(turn.manual)return done("manual","");
                result.put("followUp",turn.followUp);
                GuideAssistant assistant=new GuideAssistant(this::complete);
                phase="plan";
                long t=now();
                GuideAssistant.Plan plan;
                try{plan=assistant.plan(turn);}
                finally{result.put("planMs",now()-t);}
                if(plan.ready()&&!publicTerms(plan)){
                    thread.clear();
                    return done("filtered","");
                }
                result.put("game",plan.game).put("topic",plan.topic).put("english",plan.english);
                if(!plan.ready()){
                    thread.remember("",plan,null,now());
                    return done("clarify",plan.clarify);
                }

                phase="search";
                t=now();
                List<GuideSearch.Hit> hits;
                plan=plan.confirmed(plan.game,plan.topic);
                try{hits=research(plan);}
                finally{result.put("searchMs",now()-t);}
                result.put("hitCount",hits.size());

                phase="answer";
                t=now();
                GuideAssistant.Answer answer;
                try{answer=assistant.answer(plan,hits,now());}
                finally{result.put("answerMs",now()-t);}
                thread.remember("",plan,answer,now());
                if(answer.includedPrior)result.put("priorHit",true);
                if(answer.verified){
                    result.put("verified",true);
                    if(!offline)result.getJSONArray("urls").put(answer.source.url);
                    return done("ok",answer.line);
                }
                if(kind.equals("general")&&!proposed.isEmpty()&&answer.line.endsWith(proposed))
                    return done("general",answer.line);
                if(hits.isEmpty()&&!answer.includedPrior)return done("no_hits",answer.line);
                return done(kind.equals("unknown")?"unknown":"rejected",answer.line);
            }catch(Exception failure){
                thread.clear();
                return done(phase+"_error","");
            }
        }
    }

    private void loop()throws IOException{
        String line;
        while((line=in.readLine())!=null){
            try{
                JSONObject command=new JSONObject(line);
                if(Boolean.TRUE.equals(command.opt("reset"))){
                    thread.clear();
                    out.println(new JSONObject().put("reset",true));
                }else out.println(new Turn().run(command.getString("question")));
            }catch(JSONException malformed){
                thread.clear();
                out.println(new Turn().done("input_error",""));
            }
        }
    }

    public static void main(String[] args)throws IOException{
        if(args.length>1||args.length==1&&!"--offline".equals(args[0]))throw new IllegalArgumentException();
        new GuideDialogue(args.length==1).loop();
    }
}
