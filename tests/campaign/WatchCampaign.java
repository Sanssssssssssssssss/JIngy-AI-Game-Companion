package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** A blocking terminal in place of the HTTP socket. Only delivered lines enter the journal. */
final class WatchCampaign {
    private final BufferedReader input=new BufferedReader(new InputStreamReader(System.in,UTF_8));
    private final PrintWriter output=new PrintWriter(new OutputStreamWriter(System.out,UTF_8),true);
    private final AiriSession airi;
    private final BufferedWriter transcript;
    private final boolean scripted;
    private final List<JSONObject> prior=new ArrayList<>();
    private JSONObject row,scene;
    private int turns,issues,review;

    WatchCampaign(AiriSession airi,BufferedWriter transcript,boolean scripted){
        this.airi=airi;
        this.transcript=transcript;
        this.scripted=scripted;
    }

    // A scripted cross-episode question must retrieve its evidence through the
    // same recall tool as a live model. No answer, cue or rubric is sent to AIRI.
    private String scriptedRecall()throws Exception{
        JSONArray history=scene.getJSONArray("history");
        for(int i=0;i<history.length();i++){
            JSONObject old=prior.get(history.getInt(i)-1);
            if(old.getInt("clip")==row.getInt("clip")||!"spoken".equals(old.getString("status")))continue;
            JSONObject args=new JSONObject().put("query",old.getString("name"));
            JSONObject fn=new JSONObject().put("name","recall").put("arguments",args.toString());
            JSONObject call=new JSONObject().put("type","function").put("id","previous").put("function",fn);
            JSONObject response=new JSONObject(ProviderCheck.answer(""));
            JSONObject choice=response.getJSONArray("choices").getJSONObject(0);
            choice.put("finish_reason","tool_calls").getJSONObject("message").put("tool_calls",new JSONArray().put(call));
            return response.toString();
        }
        return null;
    }

    private String exchange(JSONObject body)throws Exception{
        JSONArray messages=body.getJSONArray("messages");
        for(int i=0;i<messages.length();i++)messages.getJSONObject(i).remove("reasoning_content");
        int step=ProviderCheck.sent.size();
        if(step==1)row.put("body",body);
        else row.append("continuations",body);
        row.put("raw","");
        String reply;
        if(scripted){
            String recall=step==1?scriptedRecall():null;
            if(recall!=null)return recall;
            String[] parts=scene.getString("fixture").split("\\|",2);
            reply=ProviderCheck.answer(new JSONObject().put("mood",parts[0]).put("line",parts[1]).toString());
        }else{
            output.println(new JSONObject(row.toString()).put("body",body).put("step",step).put("continuations",(Object)null));
            String line=input.readLine();
            if(line==null)throw new EOFException("missing completion for "+row.getString("id"));
            Object incoming;
            try{incoming=new JSONTokener(line).nextValue();}
            catch(JSONException malformed){incoming=line;}
            if(incoming instanceof JSONObject full&&full.has("choices"))reply=full.toString();
            else reply=ProviderCheck.answer(String.valueOf(incoming));
        }
        // Keep model text separately from the spoken line, e.g. after audio fallback.
        JSONArray choices=new JSONObject(reply).optJSONArray("choices");
        JSONObject choice=choices==null?null:choices.optJSONObject(0);
        JSONObject message=choice==null?null:choice.optJSONObject("message");
        row.put("raw",message==null?"":message.optString("content",""));
        return reply;
    }

    private static void seed(ProviderCheck app,PocketAgent agent)throws Exception{
        // Give every case the same tempting but unrelated records even when run on its own.
        PlaySessions sessions=new PlaySessions(app);
        sessions.append("青螺试炼",sessions.current("青螺试炼"),"游戏里盒底刻的暗号是什么？","讲解","霜杉。","");
        assert agent.backlog("青螺试炼",0,2).contains("霜杉");
        for(boolean series:new boolean[]{true,false}){
            WatchMoment other=new WatchMoment(series,"冬塔 第一集","unrelated",3000,true,1,"","");
            sessions.append(other.title,sessions.current(other.title),"这只盒子的外号是什么？","倾听","黑羽。",other.stamp());
            assert agent.backlog(other.title,0,2).contains("黑羽");
        }
    }

    private void auditHistory()throws Exception{
        JSONArray messages=row.getJSONObject("body").getJSONArray("messages");
        JSONArray problems=new JSONArray(),expected=new JSONArray();
        if(!row.getString("projection").equals("AIRI"))problems.put("projection");
        if(messages.toString().contains("霜杉")||messages.toString().contains("黑羽"))problems.put("unrelated memory");
        JSONArray history=scene.getJSONArray("history");
        // A missed or silent turn cannot appear as a delivered message.
        for(int i=0;i<history.length();i++){
            int turn=history.getInt(i);
            if(prior.get(turn-1).getString("status").equals("spoken"))expected.put(turn);
        }
        if(!messages.getJSONObject(0).getString("role").equals("system"))problems.put("system");
        JSONObject last=messages.getJSONObject(messages.length()-1);
        String current=last.getString("content");
        if(!last.getString("role").equals("user")||!current.contains(row.getString("stamp"))
                ||!current.contains(row.getString("query"))||!current.contains(BiliFeed.clean(scene.optString("bullet"),48)))
            problems.put("current evidence");
        // Inspect only evidence returned by AIRI tools. A prior question or answer
        // repeated in the model's arguments is not proof that recall succeeded.
        StringBuilder evidence=new StringBuilder();
        JSONArray continuations=row.optJSONArray("continuations");
        if(continuations!=null){
            JSONArray tail=continuations.getJSONObject(continuations.length()-1).getJSONArray("messages");
            for(int i=messages.length();i<tail.length();i++){
                JSONObject message=tail.getJSONObject(i);
                if("tool".equals(message.optString("role")))evidence.append(message.getString("content")).append('\n');
            }
        }
        if(evidence.indexOf("霜杉")>=0||evidence.indexOf("黑羽")>=0)problems.put("unrelated tool memory");
        for(JSONObject previous:prior){
            if(previous.getInt("clip")==row.getInt("clip")&&previous.getLong("ms")>row.getLong("ms")
                &&evidence.indexOf(previous.getString("stamp"))>=0)problems.put("future tool memory");
        }
        int same=0;
        for(int i=0;i<expected.length();i++){
            JSONObject prev=prior.get(expected.getInt(i)-1);
            String answer=prev.getString("line");
            if(prev.getInt("clip")!=row.getInt("clip")){
                String stamp=prev.getString("stamp");
                boolean found=evidence.toString().lines().anyMatch(s->s.contains(stamp)
                        &&s.contains(prev.getString("query"))&&s.contains(answer));
                if(!found)problems.put("missing recall "+expected.getInt(i));
                continue;
            }
            int at=1+2*same++;
            if(at+1>=messages.length()-1)continue;
            JSONObject user=messages.getJSONObject(at),assistant=messages.getJSONObject(at+1);
            String original=prev.getBoolean("aside")?prev.getString("stamp"):prev.getString("query");
            JSONObject delivered=new JSONObject(assistant.getString("content"));
            if(!user.getString("role").equals("user")||!user.getString("content").contains(original)
                    ||!assistant.getString("role").equals("assistant")||!delivered.getString("line").equals(answer)
                    ||!delivered.getString("mood").equals(prev.getString("spoken").split("\\|",2)[0]))
                problems.put("pair "+expected.getInt(i));
        }
        if(messages.length()!=2+same*2)problems.put("history length");
        row.put("expectedHistory",expected).put("pairs",(messages.length()-2)/2).put("issues",problems);
    }

    private void play(JSONObject story)throws Exception{
        prior.clear();
        ProviderCheck app=new ProviderCheck();
        PocketAgent agent=new PocketAgent(app,airi);
        seed(app,agent);
        String group=story.getString("case");
        JSONArray steps=story.getJSONArray("turns");
        for(int i=0;i<steps.length();i++){
            scene=steps.getJSONObject(i);
            boolean aside=scene.optBoolean("aside");
            String query=scene.optString("query","");
            int clip=scene.optInt("clip");
            String name=story.getJSONArray("names").getString(clip);
            String bullet=BiliFeed.clean(scene.optString("bullet",""),48);
            if(aside&&bullet.isEmpty())throw new AssertionError("no eligible evidence");
            WatchMoment moment=new WatchMoment(group.startsWith("s"),name,group+"/"+clip,
                scene.getLong("sec")*1000,true,i+1,bullet,"");
            row=new JSONObject().put("id",group+"."+(i+1)).put("case",group).put("turn",i+1)
                .put("clip",clip).put("name",name).put("ms",moment.position).put("aside",aside)
                .put("query",query).put("check",scene.getString("check")).put("stamp",moment.stamp());
            // One terminal exchange per model step, including a return from a tool.
            ReplyTransport net=new ReplyTransport(aside,false,true);
            ProviderCheck.sent.clear();
            net.probe=new ReplyTransport.Probe(){
                public void prepared(byte[] data,int frames,String model,String notes){}
                public void memory(int count,int pairs,String context){}
                public void answered(String response){}
                public void written(){
                    try{ProviderCheck.replies.add(exchange(ProviderCheck.sent.get(ProviderCheck.sent.size()-1).packet()));}
                    catch(Exception ex){throw new AssertionError("terminal exchange failed",ex);}
                }
            };
            PocketAgent.Turn answer=null;
            try{answer=agent.reply(moment.title,query,null,null,null,null,aside,net,()->true,moment);}
            catch(Exception rejected){
                if(!row.has("body"))throw rejected;
                row.put("rejection",rejected.getClass().getSimpleName());
            }
            if(ProviderCheck.sent.isEmpty()||!ProviderCheck.replies.isEmpty()||!row.has("body"))
                throw new AssertionError("incomplete terminal exchange for "+row.getString("id"));
            boolean skipped=answer==null||answer==PocketAgent.SKIP;
            boolean silent=!skipped&&"安静".equals(answer.spoken);
            String spoken=skipped?"":answer.spoken;
            String line=spoken.contains("|")?spoken.substring(spoken.indexOf('|')+1):"";
            if(!skipped&&!silent)agent.heardWhileWatching(moment,aside?null:query,answer.transcript,answer.performance,null);
            else airi.finish(null);
            row.put("source",scripted?"scripted":"stdin").put("projection",net.projection)
                .put("status",skipped?"rejected":silent?"silent":"spoken").put("spoken",spoken).put("line",line);
            auditHistory();
            CampaignSignals.score(steps,prior,row);
            if(row.getJSONArray("issues").length()>0)issues++;
            if(skipped||!Set.of("match","open").contains(row.getString("signal"))
                ||!Set.of("match","open").contains(row.getString("rawSignal")))review++;
            transcript.write(row.toString());
            transcript.newLine();
            transcript.flush();
            turns++;
            prior.add(row);
        }
        agent.reset();
    }

    public static void main(String[] args)throws Exception{
        ProviderCheck.offline();
        JSONArray stories=new JSONArray(Files.readString(Path.of(args[2])));
        List<String> selected=Arrays.asList(args[3].split(","));
        try(SessionBridge bridge=new SessionBridge(Path.of(args[1]),args[0]);
            BufferedWriter log=Files.newBufferedWriter(Path.of(args[5]),UTF_8)){
            WatchCampaign run=new WatchCampaign(bridge.airi,log,args[4].equals("scripted"));
            for(int i=0;i<stories.length();i++){
                JSONObject story=stories.getJSONObject(i);
                if(selected.contains(story.getString("case")))run.play(story);
            }
            System.err.printf("%s turns=%d context_issues=%d review_flags=%d%n",
                run.scripted?"SCRIPTED (no model)":"STDIN",run.turns,run.issues,run.review);
            if(run.scripted&&(run.issues!=0||run.review!=0))throw new AssertionError("inspect transcript");
        }
    }
}
