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
    private final BufferedReader projection;
    private final PrintWriter renderer;
    private final AiriSession airi=new AiriSession(this::route);
    private final BufferedWriter transcript;
    private final boolean scripted;
    private final List<JSONObject> prior=new ArrayList<>();
    private JSONObject row,scene;
    private int turns,issues,review;

    WatchCampaign(Process node,BufferedWriter transcript,boolean scripted){
        projection=node.inputReader(UTF_8);
        renderer=new PrintWriter(node.outputWriter(UTF_8),true);
        this.transcript=transcript;
        this.scripted=scripted;
        airi.loaded=true;
    }

    // Same bridge as WatchReplay. The bundled AIRI script owns its session.
    private void route(String js){
        int start=js.indexOf('(');
        String method=js.substring(js.lastIndexOf('.',start)+1,start);
        renderer.println("["+JSONObject.quote(method)+","+js.substring(start+1,js.lastIndexOf(')'))+"]");
        if(method.equals("begin")){
            try{
                JSONArray answer=new JSONArray(projection.readLine());
                airi.projected(answer.getInt(0),answer.getString(1));
            }catch(Exception e){throw new AssertionError(e);}
        }
    }

    private String exchange(JSONObject body)throws Exception{
        row.put("body",body);
        String reply;
        if(scripted){
            String[] parts=scene.getString("fixture").split("\\|",2);
            reply=ProviderCheck.answer(new JSONObject().put("mood",parts[0]).put("line",parts[1]).toString());
        }else{
            output.println(row);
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

    private static void seed(ProviderCheck app)throws Exception{
        // Give every case the same tempting but unrelated records even when run on its own.
        PocketAgent game=app.prefs.open("青螺试炼");
        game.remember("青螺试炼","游戏里盒底刻的暗号是什么？","讲解|霜杉。");
        assert game.backlog("青螺试炼",0,2).contains("霜杉");
        for(boolean series:new boolean[]{true,false}){
            WatchMoment other=new WatchMoment(series,"冬塔 第一集","unrelated",3000,true,1,"","");
            PocketAgent old=app.prefs.open(other.title);
            old.heardWhileWatching(other,"这只盒子的外号是什么？","倾听|黑羽。");
            assert old.backlog(other.title,0,2).contains("黑羽");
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
        if(messages.length()!=2+expected.length()*2)problems.put("history length");
        if(!messages.getJSONObject(0).getString("role").equals("system"))problems.put("system");
        JSONObject last=messages.getJSONObject(messages.length()-1);
        if(!last.getString("role").equals("user")||!last.getString("content").contains(JSONObject.quote(row.getString("name")))
                ||!row.getBoolean("aside")&&!last.getString("content").contains(JSONObject.quote(row.getString("query"))))
            problems.put("current evidence");
        for(int i=0;i<expected.length()&&i*2+2<messages.length()-1;i++){
            JSONObject prev=prior.get(expected.getInt(i)-1);
            JSONObject user=messages.getJSONObject(i*2+1),assistant=messages.getJSONObject(i*2+2);
            String answer=prev.getString("line");
            if(prev.getInt("clip")!=row.getInt("clip"))
                answer="[另一次观看「"+prev.getString("name")+"」，不属于这一幕] "+answer;
            String quoted=JSONObject.quote(prev.getString("query"));
            if(!user.getString("role").equals("user")||!user.getString("content").contains(quoted.substring(1,quoted.length()-1))
                    ||!assistant.getString("role").equals("assistant")
                    ||!assistant.getString("content").equals("小鲸说"+JSONObject.quote(answer)))
                problems.put("pair "+expected.getInt(i));
        }
        row.put("expectedHistory",expected).put("pairs",(messages.length()-2)/2).put("issues",problems);
    }

    private void play(JSONObject story)throws Exception{
        prior.clear();
        ProviderCheck app=new ProviderCheck();
        seed(app);
        PocketAgent agent=new PocketAgent(app,airi);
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
                .put("query",query).put("check",scene.getString("check"));
            // Suppress empty-response retries so each scenario step has one terminal request.
            ReplyTransport net=new ReplyTransport(aside,false,true);
            ProviderCheck.sent.clear();
            net.afterUpload=()->{
                try{ProviderCheck.replies.add(exchange(ProviderCheck.sent.get(0).packet()));}
                catch(Exception ex){throw new AssertionError("terminal exchange failed",ex);}
            };
            PocketAgent.Turn answer=null;
            try{answer=agent.reply(moment.title,query,null,null,null,null,aside,net,()->true,moment);}
            catch(Exception rejected){
                if(!row.has("body"))throw rejected;
                row.put("rejection",rejected.getClass().getSimpleName());
            }
            if(ProviderCheck.sent.size()!=1||!ProviderCheck.replies.isEmpty()||!row.has("body"))
                throw new AssertionError("expected one request and response for "+row.getString("id"));
            boolean skipped=answer==null||answer==PocketAgent.SKIP;
            boolean silent=!skipped&&"安静".equals(answer.spoken);
            String spoken=skipped?"":answer.spoken;
            String line=spoken.contains("|")?spoken.substring(spoken.indexOf('|')+1):"";
            if(!skipped&&!silent)agent.heardWhileWatching(moment,aside?null:query,spoken);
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
        Process node=new ProcessBuilder(args[0],args[1]).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try(BufferedWriter log=Files.newBufferedWriter(Path.of(args[5]),UTF_8)){
            WatchCampaign run=new WatchCampaign(node,log,args[4].equals("scripted"));
            for(int i=0;i<stories.length();i++){
                JSONObject story=stories.getJSONObject(i);
                if(selected.contains(story.getString("case")))run.play(story);
            }
            System.err.printf("%s turns=%d context_issues=%d review_flags=%d%n",
                run.scripted?"SCRIPTED (no model)":"STDIN",run.turns,run.issues,run.review);
            if(run.scripted&&(run.issues!=0||run.review!=0))throw new AssertionError("inspect transcript");
        }finally{node.destroy();}
    }
}
