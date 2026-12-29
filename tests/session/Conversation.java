package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import java.nio.file.Path;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One offline game or watch session. The next packet includes what actually made it to the stage. */
final class Conversation {
    private static final BufferedReader input=new BufferedReader(new InputStreamReader(System.in,UTF_8));

    private static String readReply(JSONObject body)throws Exception {
        System.out.println(new JSONObject().put("request",body));
        String line=input.readLine();
        if(line==null)throw new EOFException("Missing fixture reply");
        return ProviderCheck.answer(new JSONObject(line).getString("reply"));
    }

    private WatchFrames notes=new WatchFrames();
    private WatchMoment prior;
    private long version;
    private boolean waitingForPlayer;

    public static void main(String[] args)throws Exception {
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            protected URLConnection openConnection(URL url){throw new AssertionError("unexpected route");}
            protected URLConnection openConnection(URL url,Proxy proxy){
                if(proxy!=Proxy.NO_PROXY)throw new AssertionError("unexpected proxy");
                return new ProviderCheck.Fake(url){
                    public InputStream getInputStream(){
                        try{return new ByteArrayInputStream(readReply(packet()).getBytes(UTF_8));}
                        catch(Exception e){throw new AssertionError(e);}
                    }
                };
            }
        });
        Process node=new ProcessBuilder(args[1],Path.of(args[0],"tests/session/airi-stdio.cjs").toString())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            AiriSession session=new WatchReplay(node).airi;
            Conversation story=new Conversation();
            PocketAgent agent=new PocketAgent(new ProviderCheck(),session);
            for(String line;(line=input.readLine())!=null;){
                JSONObject item=new JSONObject(line);
                if(item.has("parseWatch")){
                    System.out.println(parseWatch(item));
                    continue;
                }
                if(item.optBoolean("reset")){
                    session.finish(null);story=new Conversation();
                    agent=new PocketAgent(new ProviderCheck(),session);
                    System.out.println("{\"reset\":true}");
                    continue;
                }
                SessionHost.now+=item.optLong("advance",8000);
                ProviderCheck.sent.clear();
                System.out.println(story.turn(agent,item));
            }
        } finally {node.destroy();}
    }

    // Re-run just the production validator against a stored reply. Never
    // render the text, contact a provider, or advance the test conversation.
    private static JSONObject parseWatch(JSONObject item)throws JSONException{
        JSONObject reply=item.getJSONObject("parseWatch");
        JSONObject choice=new JSONObject().put("message",reply)
            .put("finish_reason",reply.optString("finish_reason"));
        String response=new JSONObject().put("choices",new JSONArray().put(choice)).toString();
        PocketAgent.Input kind=item.optInt("frames")>0?PocketAgent.Input.VIDEO:PocketAgent.Input.VIDEO_TEXT;
        try{
            PocketAgent.Turn result=PocketAgent.parse(response,item.getBoolean("auto"),kind,item.optString("question"));
            String line=result.spoken.substring(result.spoken.indexOf('|')+1);
            return new JSONObject().put("accepted",true).put("noteChars",result.excerpt().length())
                .put("silent",result.spoken.equals("安静"))
                .put("matches",line.equals(item.optString("displayed")));
        }catch(PocketAgent.Notice|JSONException invalid){
            return new JSONObject().put("accepted",false);
        }
    }

    // Replay the player lease before ranking. Do not pre-fill the winning
    // line in a test that is supposed to exercise selection itself.
    private static WatchMoment live(JSONObject item,String question)throws Exception{
        JSONArray rows=item.getJSONArray("danmaku"),detail=item.optJSONArray("info");
        String[] info=detail==null?null:new String[]{detail.getString(0),detail.getString(1),detail.getString(2),detail.getString(3)};
        long[] at=new long[rows.length()];
        String[] words=new String[at.length];
        for(int i=0;i<at.length;i++){
            JSONArray line=rows.getJSONArray(i);
            at[i]=line.getLong(0);words[i]=line.getString(1);
        }
        String id="BV0000000001";
        long ms=item.getLong("position");
        boolean series=item.getBoolean("series");
        try(BiliFeed feed=new BiliFeed((path,until)->"")){
            feed.playerWindow(id,1,7,22,ms,!series,info,at,words);
            BiliFeed.Snapshot selected=feed.atPlayer(id,1,7,22,ms,question);
            return new WatchMoment(series,item.getString("name"),item.getString("key"),ms,true,1,selected);
        }
    }

    private JSONObject turn(PocketAgent agent,JSONObject item)throws Exception {
        String question=item.getString("question");
        boolean aside=question.isEmpty();
        if(!aside)waitingForPlayer=SceneMemory.requestsQuiet(question);
        if(waitingForPlayer)return new JSONObject().put("spoken","").put("seen","")
            .put("quiet",true).put("requests",0).put("projection","local");
        JSONArray detail=item.optJSONArray("info"),others=item.optJSONArray("chorus");
        String card="";
        if(detail!=null){
            String[] info={detail.getString(0),detail.getString(1),detail.getString(2),detail.getString(3)};
            card=BiliFeed.intro(info,!item.getBoolean("series"))+BiliFeed.caption(info[3]);
        }
        if(item.has("tagResponse")&&!item.getBoolean("series"))
            card+=BiliFeed.labels(item.getJSONObject("tagResponse").toString());
        WatchMoment clip=item.has("game")?null:item.has("danmaku")?live(item,question):new WatchMoment(item.getBoolean("series"),
            item.getString("name"),item.getString("key"),item.getLong("position"),true,1,
            BiliFeed.clean(item.optString("bullet"),48),BiliFeed.clean(item.optString("comment"),48),
                item.getLong("position"),item.getLong("position"),item.optInt("pulse"),
                item.optString("support"),item.getLong("position"),card,item.optString("forum"),others==null?"":others.toString());
        String title=clip==null?item.getString("game"):clip.title;
        JSONArray frame=item.optJSONArray("frame");
        byte[] image=frame==null?null:WatchVision.card(frame);
        WatchQuestion intent=null;
        if(clip!=null){
            if(prior==null||!clip.key.equals(prior.key)||!clip.title.equals(prior.title)
                    ||clip.position<prior.position||item.optBoolean("seek")){
                version++;
                notes=new WatchFrames();
            }
            notes.ready(SessionHost.now,version);
            clip=notes.subject(clip,question,aside,version,SessionHost.now);
            intent=clip.intent(question,aside);
            if(!intent.image)image=null;
            if(intent==WatchQuestion.FOLLOW_UP&&!clip.sceneReply())clip=notes.followScene(clip,question,version,SessionHost.now);
            else if(intent.includeNotes())clip=notes.context(clip,version,SessionHost.now);
            if(!aside)clip=notes.recall(clip,question,SessionHost.now);
            clip=clip.inViewing(notes.openedAt);
        }
        prior=clip;
        ReplyTransport net=new ReplyTransport(aside,false);
        net.atOpening=image!=null&&item.optBoolean("opening");
        PocketAgent.Turn answer;
        try {
            byte[] earlier=image!=null&&item.optJSONArray("previous")!=null&&!net.atOpening&&!item.optBoolean("seek")
                    ?WatchVision.card(item.getJSONArray("previous")):null;
            answer=agent.reply(title,question,image,earlier,null,null,aside,net,()->true,clip);
        }catch(PocketAgent.Notice failure){
            // A failed turn is a benchmark result. Don't replay a late
            // answer as if it had been delivered or lose the next question.
            return new JSONObject().put("notice",failure.getMessage()).put("spoken","")
                .put("projection",net.projection).put("requests",ProviderCheck.sent.size());
        }
        if(answer!=PocketAgent.SKIP){
            String asked=aside?null:question;
            if(clip!=null){
                if(aside)notes.noticed(clip,SessionHost.now);
                if(!answer.spoken.equals("安静"))notes.delivered(clip,asked,SessionHost.now);
                if(image!=null&&(aside||intent.rememberFrame()&&!answer.spoken.equals("安静")))
                    notes.remember(clip,answer.excerpt(),version,SessionHost.now);
                if(!answer.spoken.equals("安静"))agent.heardWhileWatching(clip,asked,answer.spoken);
            }
            else {
                if(!net.atOpening)agent.observe(title,answer,aside);
                if(!answer.spoken.equals("安静"))
                    agent.remember(title,asked,answer.spoken,net.atOpening?"":answer.seen);
            }
        }
        Performance show=answer.performance;
        return new JSONObject().put("spoken",answer.spoken).put("seen",answer.excerpt())
            .put("projection",net.projection).put("requests",ProviderCheck.sent.size())
            .put("cue",show.cue).put("intensity",show.intensity).put("beats",show.beats);
    }
}
