package cn.xiaojing.duo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.function.BooleanSupplier;

/** One worker per turn. The active transport is cancelled when the player moves on. */
public final class PocketAgent {
    private static final String SILENT = "安静";
    static final class Turn {
        final String spoken,transcript,seen,speaker;
        final Performance performance;
        Turn(String spoken,String seen){this(spoken,seen,"");}
        Turn(String spoken,String seen,String speaker){this(spoken,seen,speaker,Performance.AUTO);}
        Turn(String spoken,String seen,String speaker,Performance performance){this(spoken,seen,speaker,performance,spoken);}
        Turn(String spoken,String seen,String speaker,Performance performance,String transcript){
            this.performance=performance;this.spoken=spoken;this.seen=seen;this.speaker=speaker;
            this.transcript=transcript;
        }
        String excerpt(){
            String text=seen.trim();
            if(text.isEmpty()||"无".equals(text)||SILENT.equals(text))return "";
            return speaker.isEmpty()?text:speaker+"："+text;
        }
    }
    static final Turn SKIP = new Turn(SILENT,"");
    private final SceneMemory scene = new SceneMemory();
    // An accepted observation can outlive its interrupted subtitle.
    private Turn pendingPage;
    private final PlaySessions sessions;
    private String sessionId="",saved="";
    private String networkScope="",conversationId;
    private long networkRevision;
    private final AgentHost app;
    final WhaleBook book;
    private final ArrayDeque<String[]> recent = new ArrayDeque<>();
    private String game="";
    private volatile ReplyTransport active;
    private static final class Pause {
        final long revision,until;
        final boolean explicit;
        Pause(long revision,long now,long wait){
            this.revision=revision;
            explicit=wait>0;
            until=now+(explicit?wait:30000);
        }
    }
    private volatile Pause pause;
    // One account spans game and video sessions. Only a server deadline
    // can hold a player question. A bare 429 backs off background traffic.
    long retryIn(boolean ambient){
        Pause p=pause;
        if(p==null||!ambient&&!p.explicit||app.revision()!=p.revision)return 0;
        return Math.max(0,p.until-app.elapsedRealtime());
    }
    private String quoteRun="",quotePrefix="";
    private long quoteId;
    synchronized void quoteLine(String title,String run,long id,String prefix){
        if(run!=null&&id>0&&id<Long.MAX_VALUE-2&&prefix!=null&&prefix.length()<=110
                &&run.equals(sessions.selected(title))){
            quoteRun=run;quoteId=id;quotePrefix=prefix;
        }
    }

    private final AiriSession session;
    private volatile WebResearch browsing;
    PocketAgent(AgentHost host,AiriSession session){
        this.session=session;
        app=host;
        sessions = new PlaySessions(app);
        book=new WhaleBook(app.store("whale.notes"));
    }

    public synchronized void reset() {
        cancel();
        session.clear();
        game = sessionId = saved = quoteRun = quotePrefix = "";quoteId=0;
        networkScope="";
        recent.clear();scene.clear();
    }

    String games(){return sessions.games();}
    String library(){return sessions.library();}
    String currentRun(String game){return sessions.selected(game);}
    private static boolean mediaGroup(String name){
        return WatchMoment.SERIES.equals(name)||WatchMoment.VIDEO.equals(name);
    }
    // null requires a manual choice. An empty result means the current game
    // already matches or there is no known game in the window title.
    String matchGame(ScreenSource source,String selected){
        String label=source==null?"":source.gameLabel(selected);
        if(label.isEmpty()||mediaGroup(label))return "";
        return sessions.matchTitle(label,ScreenSource::normal);
    }
    boolean allowGame(String title){
        return title!=null&&!mediaGroup(title.trim())&&sessions.allowTitle(title);
    }
    String sessions(String title){return sessions.list(title);}
    String backlog(String title,long before,int limit){
        String id=sessions.selected(title);
        String rows=sessions.backlog.page(title,id,before,limit);
        return id.equals(sessions.selected(title))?rows:"{\"rows\":[],\"more\":false,\"before\":0}";
    }
    String dialoguePage(String title,String expected,long before,int limit,WatchMoment clip,
                        java.util.function.BooleanSupplier stopped){
        boolean video=WatchMoment.VIDEO.equals(title)||WatchMoment.SERIES.equals(title);
        if(video!=(clip!=null)||video&&!title.equals(clip.title))return Backlog.EMPTY_PAGE;
        String id=sessions.selected(title);
        if(id.isEmpty()||expected!=null&&!id.equals(expected))return Backlog.EMPTY_PAGE;
        WatchMemory scope=video?new WatchMemory(clip):null;
        String page=sessions.backlog.page(title,id,before,Math.min(limit,50),e->{
            if(e.answer.isEmpty())return scope==null&&!e.question.isEmpty()&&!e.seen.isEmpty();
            return !"安静".equals(e.answer)&&(scope==null||scope.atPlayhead(e.seen));
        },stopped);
        return !stopped.getAsBoolean()&&id.equals(sessions.selected(title))?page:Backlog.EMPTY_PAGE;
    }
    synchronized boolean session(String title,String op,String id){
        reset();
        return sessions.action(title,op,id);
    }
    private static String[] entries(JSONArray a,int limit){
        String[] out=new String[a==null?0:Math.min(limit,a.length())];
        for(int i=0;i<out.length;i++)out[i]=a.optString(i,"");
        return out;
    }
    private void openSession(String title){openSession(title,true);}
    private void openSession(String title,boolean create){
        recent.clear();scene.clear();
        game=title;
        String[] run=sessions.open(title,create);
        sessionId=run[0];saved=run[1];
        if(saved.isEmpty())return;
        try{
            JSONObject s=new JSONObject(saved);
            long now=app.elapsedRealtime(),wall=System.currentTimeMillis();
            scene.restore(entries(s.optJSONArray("screen"),5),s.optInt("folds",0));
            JSONArray tail=PlaySessions.history(s.optJSONArray("turns"));
            for(int i=0;i<tail.length();i++){
                JSONArray p=tail.getJSONArray(i);
                recent.addLast(new String[]{p.getString(1),p.getString(2),p.getString(3)});
                scene.restoredTurn(now-(wall-p.getLong(0)),recent.getLast());
            }
            scene.compact(recent,now);
        }catch(JSONException ignored){saved="";}
    }
    private JSONArray recentPairs(){
        JSONArray pairs=new JSONArray();
        java.util.Iterator<Long> times=scene.newestTimes();
        java.util.Iterator<String[]> turns=recent.descendingIterator();
        java.util.ArrayDeque<JSONArray> tail=new java.util.ArrayDeque<>();
        long epoch=System.currentTimeMillis()-app.elapsedRealtime();
        while(turns.hasNext()&&tail.size()<PlaySessions.RESUME_PAIRS){
            String[] p=turns.next();
            tail.addFirst(new JSONArray().put(epoch+times.next()).put(p[0]).put(p[1]).put(p[2]));
        }
        for(JSONArray pair:tail)pairs.put(pair);
        return pairs;
    }
    private void checkpoint(){
        if(sessionId.isEmpty())return;
        try{
            JSONObject s=saved.isEmpty()?new JSONObject():new JSONObject(saved);
            s.put("turns",recentPairs()).put("folds",scene.folds()).put("screen",new JSONArray(scene.excerpts()));
            // Trim whole oldest pairs before saving. JSON escaping can make a
            // dozen otherwise valid replies too large for a compact checkpoint.
            JSONArray tail=s.getJSONArray("turns");
            String now=s.toString();
            while(now.length()>PlaySessions.SNAPSHOT_LIMIT&&tail.length()>0){
                tail.remove(0);now=s.toString();
            }
            if(!now.equals(saved)){
                sessions.save(game,sessionId,now);
                saved=now;
            }
        }catch(JSONException ignored){}
    }
    public synchronized void cancel() {
        archivePage();
        if(session!=null)session.finish(null);
        ReplyTransport old = active;
        active = null;
        if(old!=null)old.cancel();
        if(browsing!=null){browsing.cancel();browsing=null;}
    }

    static String publicMessage(Exception e){
        return e instanceof Notice ? e.getMessage() : "刚才没接上，你的话还在。";
    }
    static final class Notice extends IOException {
        Notice(String publicText) { super(publicText); }
    }

    // One voice across play and viewing. The asset is immutable for this install.
    private volatile String character;
    private String persona() throws IOException {
        String text=character;
        if(text==null)character=text=read(app.asset("persona.txt"),32768).trim();
        return text;
    }

    private static String read(InputStream input, int limit) throws IOException {
        return read(input,limit,null,null);
    }
    private static String read(InputStream input,int limit,ReplyTransport net,java.util.function.BooleanSupplier valid) throws IOException {
        try (InputStream in = input) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                if(net!=null)net.check(valid);
                if (out.size() + n > limit) throw new IOException();
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8").trim();
        }
    }

    synchronized void heardWhileWatching(WatchMoment clip,String question,String spoken,Performance act,Runnable stored){
        if(!game.equals(clip.title)||spoken.indexOf('|')<0)return;
        int split=spoken.indexOf('|');
        String line=spoken.substring(split+1);
        if(session!=null)session.finish(line);
        sessions.append(game,sessionId,question==null?"":question,spoken.substring(0,split),line,clip.stamp(),act,stored);
    }

    private static JSONObject image(byte[] bytes)throws JSONException{
        String url="data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(bytes);
        return new JSONObject().put("type","image_url").put("image_url",new JSONObject().put("url",url));
    }
    void observe(String title,Turn turn){observe(title,turn,false);}
    synchronized void observe(String title,Turn turn,boolean ambient){
        if(game.equals(title)&&!turn.seen.isEmpty()){
            archivePage();
            boolean fresh=scene.see(turn.excerpt());
            if(fresh){
                pendingPage=turn;
                if(ambient&&SILENT.equals(turn.spoken))archivePage();
            }
            checkpoint();
        }
    }
    // A missed line can be reported after cancellation or after a later page
    // arrived. Consume the matching observation once, without the unsent line.
    private void archivePage(){
        if(pendingPage==null)return;
        sessions.append(game,sessionId,"","倾听","",pendingPage.excerpt());
        pendingPage=null;
    }
    synchronized void missedRemark(String title,Turn t){
        if(game.equals(title)&&t==pendingPage)archivePage();
    }
    // An old frame is evidence for later recall, never the current scene or a spoken line.
    synchronized boolean archiveLate(String title,Turn turn){
        if(!game.equals(title)||sessionId.isEmpty()||!sessionId.equals(sessions.selected(title)))return false;
        String excerpt=PlaySessions.safe(turn.excerpt(),100);
        if(excerpt.isEmpty())return false;
        sessions.append(title,sessionId,"","倾听","",excerpt);
        return true;
    }
    synchronized int folds(){return scene.folds();}
    // A delivered reading is a quote from the screen, not a line spoken by
    // the character in a future turn. Reuse the journal's reading format.
    synchronized void reading(String title,String query,Turn turn){
        if(!game.equals(title)||turn.spoken.indexOf('|')<0)return;
        if(pendingPage==turn)pendingPage=null;
        else archivePage();
        String text=turn.spoken.substring(turn.spoken.indexOf('|')+1);
        if(session!=null)session.finish(text);
        sessions.append(title,sessionId,query,"倾听","",text);
    }
    void remember(String title,String user,String spoken){remember(title,user,spoken,"");}
    void remember(String title,String user,String spoken,String seen){
        remember(title,user,spoken,seen,Performance.AUTO);
    }
    synchronized void remember(String title,String user,String spoken,String seen,Performance act){
        if(!game.equals(title)||spoken.indexOf('|')<0)return;
        if(pendingPage!=null&&pendingPage.transcript.equals(spoken)&&pendingPage.seen.equals(seen)){
            seen=pendingPage.excerpt();
            pendingPage=null;
        }else archivePage();
        String line=spoken.substring(spoken.indexOf('|')+1);
        if(session!=null)session.finish(line);
        long now=app.elapsedRealtime();
        if(user!=null){
            recent.addLast(new String[]{user,spoken.substring(0,spoken.indexOf('|')),line});
            scene.compact(recent,now);
        }
        sessions.append(title,sessionId,user,spoken.substring(0,spoken.indexOf('|')),line,seen,act,null);
        checkpoint();
    }


    // The journal is ordered by delivery, scoped by game/save or viewing session.
    // No question classification: the same history and capabilities serve every request.
    private List<Backlog.Entry> journal(String title,String run,int limit,BooleanSupplier valid){
        return sessions.backlog==null?java.util.Collections.emptyList():
            sessions.backlog.fetch(title,run,0,limit,()->!valid.getAsBoolean());
    }
    private static boolean visible(Backlog.Entry e,WatchMemory here,boolean ambient){
        return (!ambient||WatchMemory.publicObservation(e,here))&&(here==null||here.atPlayhead(e.seen));
    }
    private static JSONArray pair(Backlog.Entry e){
        JSONArray row=new JSONArray().put(e.time).put(e.question).put(e.answer).put(e.seen).put(e.mood);
        if(e.cue!=0||e.intensity!=2||!e.routine.isEmpty())row.put(e.cue).put(e.intensity);
        if(!e.routine.isEmpty())row.put(e.routine);
        return row;
    }
    private String recall(String title,String run,WatchMoment clip,String query,boolean ambient,BooleanSupplier valid){
        return WatchMemory.search(journal(title,run,Backlog.CAPACITY,valid),clip,query,ambient);
    }
    private String note(String title,String line){
        WhaleBook.Page page=book.open(title);
        String safe=PlaySessions.safe(line,192);
        if(safe.isEmpty()||line.length()>192||PlaySessions.privateTurn("",safe))return "未写入，请省略隐私、精简内容。";
        String next=page.text.isEmpty()?safe:page.text+"\n"+safe;
        if(java.util.Arrays.asList(page.text.split("\n")).contains(safe))return "已记过。";
        if(next.length()>192)return "本子已满，已有笔记未改动。";
        return book.save(page,next)==WhaleBook.Saved.OK?"已记下。":"没有写入，笔记可能刚被修改。";
    }
    private static JSONObject video(WatchMoment c,JSONArray history)throws JSONException{
        JSONObject video=new JSONObject().put("播放",c.stamp()).put("播放中",c.playing).put("播放毫秒",c.position);
        if(!c.card.isEmpty())video.put("投稿",c.card);
        if(!c.notes.isEmpty())video.put("之前的画面",c.notes);
        if(!c.reactions.isEmpty())video.put("近期观众",c.reactions);
        if(!c.comment.isEmpty())video.put("评论",c.comment).put("评论毫秒",c.commentMs);
        if(!c.forum.isEmpty())video.put("无时间戳评论（仅供讨论）",c.forum);
        if(!c.support.isEmpty())video.put("同期弹幕",c.support).put("同期弹幕毫秒",c.supportMs);
        if(!c.chorus.isEmpty())video.put("共鸣",c.chorus);
        if(c.pulse>0)video.put("热度",c.pulse);
        String quote=c.bullet;
        long at=c.bulletMs;
        if(!c.around.isEmpty()){
            JSONArray rows=new JSONArray(c.around);
            // A brief line may be below the automatic reaction threshold.
            // Keep the last visible one addressable on the same 5.5 s clock,
            // without changing the player's trigger score or choosing a reply.
            for(int i=rows.length()-1;quote.isEmpty()&&i>=0;i--){
                JSONArray row=rows.getJSONArray(i);
                long time=row.getLong(0);
                String text=row.getString(1);
                if(time>=0&&time<=c.position&&c.position-time<=5500&&text.startsWith("弹幕：")){
                    quote=text.substring(3);
                    at=time;
                    rows.remove(i);
                }
            }
            if(rows.length()>0)video.put("近45秒观众原文和来源（毫秒）",rows);
        }
        if(!quote.isEmpty())video.put("此刻弹幕",quote).put("弹幕毫秒",at);
        // AIRI already carries the last exchange as ordered dialogue.
        // Pin its playhead without repeating an old question beside the new one.
        if(history.length()>0){
            JSONArray pair=history.getJSONArray(history.length()-1);
            video.put("上一轮对话",new JSONObject().put("当时播放",pair.getString(3)));
        }
        return video;
    }

    private JSONObject complete(JSONObject packet,Provider provider,ReplyTransport net,BooleanSupplier valid,
                                byte[] previous,byte[] frame,java.util.Map<String,String> thinking,String notes)throws Exception{
        net.check(valid);
        JSONArray messages=packet.getJSONArray("messages");
        boolean attach=frame!=null;
        for(int i=messages.length()-1;i>=0;i--){
            JSONObject m=messages.getJSONObject(i);
            JSONArray calls=m.optJSONArray("tool_calls");
            if(calls!=null&&calls.length()>0){
                String history=thinking.get(calls.getJSONObject(0).optString("id"));
                if(history!=null)m.put("reasoning_content",history);
            }
            if(attach&&"user".equals(m.optString("role"))){
                JSONArray parts=new JSONArray();
                if(previous!=null)parts.put(image(previous));
                parts.put(image(frame)).put(new JSONObject().put("type","text").put("text",m.optString("content")));
                m.put("content",parts);
                attach=false;
            }
        }
        packet.put("model",provider.model).put("stream",false);
        byte[] body=provider.agentRequest(packet).toString().getBytes(StandardCharsets.UTF_8);
        // Traces never include the provider's private reasoning.
        net.initialPacket(body,frame==null?0:previous==null?1:2,provider.model,notes);
        net.modelCalls++;
        JSONObject priorUsage=null;
        for(;;){
            java.net.HttpURLConnection conn=net.send(provider,body,valid,()->net.check(valid));
            int status=net.status;
            if((status==502||status==503)&&net.retryUnavailable(conn.getHeaderField("Retry-After"),valid))continue;
            if(status==429){
                long config=app.revision();
                String header=conn.getHeaderField("Retry-After");
                long wait=ReplyTransport.retryDelay(header,System.currentTimeMillis());
                if(wait==0&&Provider.COMMAND.equals(provider.type)){
                    InputStream error=conn.getErrorStream();
                    if(error!=null)try{
                        String text=read(error,4096,net,valid);
                        wait=ReplyTransport.commandDelay(text,System.currentTimeMillis());
                    }catch(IOException ignored){ /* The HTTP status alone is sufficient. */ }
                }
                // A replacement turn can cancel the sleep inside retryPinned.
                // Record the deadline before sleeping so it survives that cancellation.
                synchronized(this){
                    net.check(valid);
                    pause=new Pause(config,app.elapsedRealtime(),wait);
                }
                if(net.retryPinned(wait,valid))continue;
                net.retrySeconds=(int)((wait+999)/1000);
                throw new Notice(ReplyTransport.busyMessage(wait));
            }
            if(status!=200)throw new IOException("model HTTP "+status);
            synchronized(this){
                net.check(valid);
                pause=null;
            }
            JSONObject raw=new JSONObject(read(conn.getInputStream(),524288,net,valid));
            net.received=net.elapsed();
            net.close();
            if(!provider.accepts(raw.optString("model")))throw new IOException("model");
            JSONObject answer=provider.agentResponse(raw);
            if(net.probe!=null)net.probe.answered(answer.toString());
            JSONObject choice=answer.getJSONArray("choices").getJSONObject(0);
            if("empty".equals(choice.optString("finish_reason"))&&net.retryEmpty()){
                priorUsage=answer.optJSONObject("usage");
                continue;
            }
            if(priorUsage!=null&&answer.has("usage")){
                JSONObject usage=answer.getJSONObject("usage");
                for(String field:new String[]{"prompt_tokens","completion_tokens","total_tokens"})
                    if(usage.has(field))usage.put(field,usage.getLong(field)+priorUsage.optLong(field));
            }
            if(Provider.COMMAND.equals(provider.type)&&"tool_calls".equals(choice.optString("finish_reason"))){
                JSONObject message=raw.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
                if(message.opt("reasoning_content") instanceof String)
                    thinking.put(message.getJSONArray("tool_calls").getJSONObject(0).getString("id"),message.getString("reasoning_content"));
            }
            return answer;
        }
    }

    Turn reply(String title,String query,byte[] frame,byte[] previous,String review,String caption,
               boolean ambient,ReplyTransport net,BooleanSupplier allowed)throws Exception{
        return reply(title,query,frame,previous,review,caption,ambient,net,allowed,null);
    }
    Turn reply(String title,String query,byte[] frame,byte[] previous,String review,String caption,
               boolean ambient,ReplyTransport net,BooleanSupplier allowed,WatchMoment clip)throws Exception{
        if(!ambient){
            if(clip!=null)net.sceneBound();
            else if(frame!=null||previous!=null)net.gameFrame();
            else net.textOnly();
        }
        final WebResearch web=new WebResearch(net.probe==null?null:net.probe::webAttempt);
        final String run;
        final long anchor,revision;
        final String scope;
        synchronized(this){
            if(!allowed.getAsBoolean()||active!=null&&ambient)return SKIP;
            long delay=retryIn(ambient);
            if(delay>0){
                net.retrySeconds=(int)((delay+999)/1000);
                if(ambient)return SKIP;
                throw new Notice(ReplyTransport.busyMessage(delay));
            }
            cancel();
            if(!game.equals(title)||sessionId.isEmpty())openSession(title);
            run=sessionId;
            scope=PlaySessions.key(title)+"/"+run+(clip==null?"":"/"+clip.key);
            revision=app.revision();
            // Keep provider affinity for this AIRI conversation only. Never
            // send local game, save or video identifiers in transport headers.
            if(!networkScope.equals(scope)||networkRevision!=revision){
                networkScope=scope;
                networkRevision=revision;
                conversationId=java.util.UUID.randomUUID().toString();
            }
            net.conversationId=conversationId;
            anchor=!ambient&&run.equals(quoteRun)&&query.startsWith(quotePrefix)?quoteId:0;
            if(!ambient){quoteRun=quotePrefix="";quoteId=0;}
            active=net;browsing=web;
        }
        BooleanSupplier live=()->active==net&&allowed.getAsBoolean()&&revision==app.revision();
        try{
            Provider provider=app.provider();
            net.provider=provider.label();net.projection="AIRI";
            WatchMemory here=clip==null?null:new WatchMemory(clip);
            JSONArray pairs=new JSONArray(),observations=new JSONArray();
            final int recentRows=128,historyLimit=50;
            List<Backlog.Entry> rows=journal(title,run,recentRows,live);
            for(Backlog.Entry e:rows){
                if(!visible(e,here,ambient))continue;
                if(!e.answer.isEmpty())pairs.put(pair(e));
                if(!e.seen.isEmpty()&&(clip==null||e.answer.isEmpty()))observations.put(e.seen);
            }
            // Silent observations and other episodes can fill the entire recent
            // window. Restore only older dialogue, never old scene observations.
            if(!ambient&&pairs.length()<historyLimit&&rows.size()==recentRows){
                JSONArray history=new JSONArray();
                for(Backlog.Entry e:sessions.backlog.olderDialogue(title,run,rows.get(0).id,historyLimit-pairs.length(),
                        e->visible(e,here,false),()->!live.getAsBoolean()))
                    history.put(pair(e));
                for(int i=0;i<pairs.length();i++)history.put(pairs.get(i));
                pairs=history;
            }
            // The journal read can time out behind slow storage. The resume
            // snapshot contains whole, privacy-checked pairs from this run only.
            if(rows.isEmpty()&&clip==null&&!ambient)synchronized(this){
                net.check(live);
                JSONArray turns=PlaySessions.history(recentPairs());
                for(int i=0;i<turns.length();i++){
                    JSONArray pair=turns.getJSONArray(i);
                    pairs.put(new JSONArray().put(pair.getLong(0)).put(pair.getString(1)).put(pair.getString(3)).put("").put(pair.getString(2)));
                }
                for(String text:scene.excerpts())observations.put(text);
            }
            while(observations.length()>50)observations.remove(0);
            JSONObject data=new JSONObject().put("当前",title).put("此前观察",observations)
                .put("画面",frame==null?"未提供":previous==null?"当前帧":"先上一帧，后当前帧").put("来源",net.origin);
            if(net.mic!=null&&net.mic.overlap!=null)data.put("插话时机",net.mic.overlap);
            if(net.readPage!=null)data.put("来源","玩家点按朗读").put("画面",
                net.readPage==ReplyTransport.ReadPage.PREVIOUS?"上一页截图":"本页截图");
            if(clip!=null){
                JSONObject watching=video(clip,pairs);
                if(frame!=null&&net.imagePosition>=0){
                    JSONArray positions=new JSONArray();
                    if(previous!=null)positions.put(net.previousPosition);
                    positions.put(net.imagePosition);
                    watching.put("附图播放毫秒（按发送顺序）",positions);
                    if(net.mic!=null&&clip.position>=0){
                        watching.put("开口播放毫秒",clip.position);
                        if(net.imagePosition>clip.position+500)data.put("画面","开口后补拍，可能已经切镜");
                    }
                }
                data.put("一起看",watching);
            }
            if(review!=null)data.put("前页",review);
            if(caption!=null)data.put("字幕",caption);
            if(!ambient)data.put("笔记",book.read(title));
            if(anchor>0&&sessions.backlog!=null){
                for(Backlog.Entry e:sessions.backlog.fetch(title,run,anchor+1,1,()->!live.getAsBoolean()))
                    if(e.id==anchor&&visible(e,here,false))data.put("朋友引用",e.view(true));
            }
            String sceneText=data.toString();
            JSONObject context=new JSONObject().put("system",persona()).put("stage",ambient?Performance.OBSERVE:Performance.PROMPT)
                .put("watching",clip!=null)
                .put("quote",clip!=null&&!ambient?WatchMemory.quotation(clip,pairs):null)
                .put("scene",sceneText).put("model",provider.model).put("tools",true)
                .put("images",frame==null?0:previous==null?1:2);
            java.util.Map<String,String> thinking=new java.util.HashMap<>();
            String escaped=clip==null?"":JSONObject.quote(clip.notes);
            String transientNotes=escaped.length()<=2?"":escaped.substring(1,escaped.length()-1);
            // Hold updates with their own turn until the stage confirms the answer.
            // Background updates have no separate stage slot and play with the answer.
            java.util.ArrayList<String> remarks=new java.util.ArrayList<>();
            JSONObject result=session.run(scope,pairs,ambient?"新的上屏观察":query,ambient,context,live,step->{
                net.check(live);
                if("model".equals(step.optString("op"))){
                    JSONObject packet=step.getJSONObject("packet");
                    if(net.probe!=null&&net.modelCalls==0)
                        net.probe.memory(folds(),step.getInt("historyPairs"),clip==null?sceneText:clip.stamp());
                    if("high".equals(packet.optString("reasoning_effort")))net.extend(false);
                    if(net.probe!=null)net.probe.budget(step.optString("budget","{}"),net.replyDeadline());
                    return complete(packet,provider,net,live,previous,frame,thinking,transientNotes);
                }
                String name=step.getString("name");
                net.tool(name);
                JSONObject args=step.getJSONObject("args");
                String words=args.optString("query"),line=args.optString("line").trim();
                net.extend("search".equals(name)||"read".equals(name));
                switch(name){
                    case "consider":return "本轮已启用高推理预算。";
                    case "search":
                    case "read":{
                        boolean reading="read".equals(name);
                        String source=args.optString("source",reading?"page":"EXA");
                        String url=args.optString("url"),find=args.optString("find");
                        String page=web.runTool(()->{
                            if("EXA".equalsIgnoreCase(source))
                                return ExaSearch.call(web,reading,reading?url:words,reading?find:args.optString("objective"));
                            if("WIKI".equals(source)||"CHAPTERS".equals(source))
                                return GameWiki.call(web,reading,source,reading?url:words,find);
                            return reading?web.read(url,find):web.search(words,source);
                        });
                        net.check(live);
                        if(net.probe!=null)net.probe.webResult(step.optString("callId"),name,page);
                        if(reading&&page.startsWith("https://"))net.event("agentSource",page.split("\n",2)[0],"");
                        return page;
                    }
                    case "observe":return sceneText;
                    case "recall":return recall(title,run,clip,words,ambient,live);
                    case "remember":
                        java.util.concurrent.CountDownLatch stored=new java.util.concurrent.CountDownLatch(1);
                        synchronized(this){
                            net.check(live);
                            if(clip==null&&!ambient)return note(title,line);
                            // Keep time-sensitive observations inside their original timeline.
                            String mark=WatchMemory.note(clip,ambient,line);
                            if(line.isEmpty()||PlaySessions.safe(mark,100).isEmpty()||mark.length()>100)
                                return "没写下，请用更短的非隐私摘要。";
                            sessions.append(title,run,"","倾听","",mark,Performance.AUTO,stored::countDown);
                        }
                        // The UI also takes this monitor to retire the turn.
                        return stored.await(1,java.util.concurrent.TimeUnit.SECONDS)?"已记在本局。":"这次没有写入。";
                    case "quiet":net.event("quiet","","");return "暂停主动发言，等朋友开口。";
                    case "progress":
                        if(ambient){remarks.add(line);return "随本轮发言一起呈现。";}
                        if(net.events==null)return "没有接收进度的前台。";
                        net.event("agentProgress",line,args.optString("mood","思考"));
                        remarks.add(line);
                        return "已交给屏幕。";
                    default:return "工具不可用。";
                }
            });
            net.check(live);
            // A text answer (including a web excerpt) is already recorded as
            // speech. Without a screen source it cannot be a new observation.
            boolean hasScreen=frame!=null||caption!=null&&!caption.trim().isEmpty()
                ||review!=null&&!review.trim().isEmpty();
            String line=result.optString("line").trim(),seen=hasScreen?result.optString("seen").trim():"";
            String transcript=line;
            if(!remarks.isEmpty()){
                if(!line.isEmpty()&&!remarks.contains(line))remarks.add(line);
                String combined=String.join(" ",remarks);
                // Preserve a complete final answer if the journal cannot fit both.
                if(ambient||combined.length()<=8192)transcript=combined;
                if(ambient)line=combined;
            }
            String mood=Performance.voice(result);
            Performance act=Performance.parse(result,line,mood);
            if(line.isEmpty())return new Turn(SILENT,seen,"",act);
            return new Turn(mood+"|"+line,seen,result.optString("speaker"),act,mood+"|"+transcript);
        }catch(Exception ex){
            synchronized(this){
                if(!live.getAsBoolean())return SKIP;
                session.finish(null);
            }
            throw ex;
        }finally{
            synchronized(this){if(active==net){active=null;browsing=null;}}
            web.cancel();net.close();
        }
    }
}
