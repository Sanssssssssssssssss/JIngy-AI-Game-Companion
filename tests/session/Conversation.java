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
        JSONObject step=new JSONObject(line);
        return step.has("response")?step.getJSONObject("response").toString():ProviderCheck.answer(step.getString("reply"));
    }

    private WatchFrames notes=new WatchFrames();
    private WatchMoment prior;
    private long version;
    private boolean waitingForPlayer;

    public static void main(String[] args)throws Exception {
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            // Only the model transport is bridged. If the model elects to
            // browse, let the real tool report the offline connection and
            // keep its decision in the trace, including the next reply.
            protected URLConnection openConnection(URL url)throws IOException{
                throw new ConnectException("Web access disabled in the conversation fixture");
            }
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
        try(SessionBridge bridge=new SessionBridge(Path.of(args[0]),args[1])){
            AiriSession session=bridge.airi;
            Conversation story=new Conversation();
            ProviderCheck host=new ProviderCheck();
            PocketAgent agent=new PocketAgent(host,session);
            for(String line;(line=input.readLine())!=null;){
                JSONObject item=new JSONObject(line);
                if(item.optBoolean("reset")){
                    session.finish(null);story=new Conversation();
                    host=new ProviderCheck();
                    agent=new PocketAgent(host,session);
                    System.out.println("{\"reset\":true}");
                    continue;
                }
                SessionHost.now+=item.optLong("advance",8000);
                if(item.has("archive")){
                    seed(host,item.getString("game"),item.getJSONObject("archive"));
                    agent=new PocketAgent(host,session);
                }
                ProviderCheck.sent.clear();
                System.out.println(story.turn(agent,item));
            }
        }
    }

    // Seed a synthetic journal, never the prompt. Only real retrieval can
    // bring an old exchange outside the recent window back into view.
    private static void seed(ProviderCheck host,String game,JSONObject archive)throws Exception{
        PlaySessions saves=new PlaySessions(host);
        String run=saves.current(game);
        JSONArray entries=archive.getJSONArray("rows");
        for(int i=0;i<entries.length();i++){
            JSONObject row=entries.getJSONObject(i);
            saves.append(game,run,row.optString("question"),row.optString("mood","倾听"),
                    row.optString("answer"),row.optString("seen"));
        }
        int gap=archive.optInt("gap");
        if(gap<0||gap>1000)throw new IllegalArgumentException("Invalid archive gap");
        for(int i=0;i<gap;i++)saves.append(game,run,"下一圈"+i,"倾听","跑完"+i,"");
        host.ageJournal(game,run,entries.length()+gap,archive.getInt("days"));
        saves.save(game,run,"{\"turns\":[]}");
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
            BiliFeed.Snapshot selected=feed.atPlayer(id,1,7,22,ms);
            return new WatchMoment(series,item.getString("name"),item.getString("key"),ms,true,1,selected);
        }
    }

    private JSONObject turn(PocketAgent agent,JSONObject item)throws Exception {
        String question=item.getString("question");
        boolean aside=question.isEmpty();
        if(!aside)waitingForPlayer=false;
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
        if(clip!=null){
            if(prior==null||!clip.key.equals(prior.key)||!clip.title.equals(prior.title)
                    ||clip.position<prior.position||item.optBoolean("seek")){
                version++;
                notes=new WatchFrames();
            }
            notes.ready(SessionHost.now,version);
            clip=notes.context(clip,version,SessionHost.now);
            clip=notes.recentAudience(clip,SessionHost.now).inViewing(notes.openedAt);
        }
        prior=clip;
        ReplyTransport net=new ReplyTransport(aside,false);
        if(aside)net.origin=clip==null?"上屏":"播放进度";
        net.events=(name,line,mood)->{if(name.equals("quiet"))waitingForPlayer=true;};
        net.atOpening=image!=null&&item.optBoolean("opening");
        PocketAgent.Turn answer;
        try {
            // In a video, "previous" models a valid sample from before mic-down.
            // Only the game path pins a voice question to a single frame.
            byte[] earlier=image!=null&&item.optJSONArray("previous")!=null&&(clip!=null||!net.atOpening)&&!item.optBoolean("seek")
                    ?WatchVision.card(item.getJSONArray("previous")):null;
            answer=agent.reply(title,question,image,earlier,null,null,aside,net,()->true,clip);
        }catch(PocketAgent.Notice | java.net.SocketTimeoutException failure){
            // A failed turn is a benchmark result. Don't replay a late
            // answer as if it had been delivered or lose the next question.
            return new JSONObject().put("notice",failure instanceof PocketAgent.Notice?failure.getMessage():"timeout").put("spoken","")
                .put("projection",net.projection).put("requests",ProviderCheck.sent.size());
        }
        if(answer!=PocketAgent.SKIP){
            String asked=aside?null:question;
            if(clip!=null){
                if(aside)notes.noticed(clip,SessionHost.now);
                if(!answer.spoken.equals("安静"))notes.noticed(clip,SessionHost.now);
                if(image!=null&&(aside||!answer.spoken.equals("安静")))
                    notes.remember(clip,answer.excerpt(),version,SessionHost.now);
                if(!answer.spoken.equals("安静"))agent.heardWhileWatching(clip,asked,answer.transcript,answer.performance,null);
            }
            else {
                if(!net.atOpening)agent.observe(title,answer,aside);
                if(!answer.spoken.equals("安静"))
                    agent.remember(title,asked,answer.transcript,net.atOpening?"":answer.seen,answer.performance);
            }
        }
        Performance show=answer.performance;
        return new JSONObject().put("spoken",answer.spoken).put("seen",answer.excerpt())
            .put("transcript",answer.spoken.equals(answer.transcript)?null:answer.transcript)
            .put("projection",net.projection).put("requests",ProviderCheck.sent.size())
            .put("cue",show.cue).put("intensity",show.intensity).put("beats",show.beats).put("routine",show.routine);
    }
}
