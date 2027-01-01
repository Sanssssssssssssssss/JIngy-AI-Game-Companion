package cn.xiaojing.duo;

import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Transport fixtures make opposite choices for identical inputs. The host must deliver both. */
final class AgentRoundTrip {
    static String call(String name,String key,String value)throws Exception{
        var fn=new JSONObject().put("name",name).put("arguments",new JSONObject().put(key,value).toString());
        var call=new JSONObject().put("id","t_"+name).put("type","function").put("function",fn);
        var r=new JSONObject(ProviderCheck.answer(""));
        var choice=r.getJSONArray("choices").getJSONObject(0);
        choice.put("finish_reason","tool_calls").getJSONObject("message").put("tool_calls",new JSONArray().put(call));
        return r.toString();
    }
    private static JSONObject last()throws Exception{
        return ProviderCheck.sent.get(ProviderCheck.sent.size()-1).packet();
    }
    private static String conversation(){
        String id=ProviderCheck.sent.get(ProviderCheck.sent.size()-1).getRequestProperty("CommandCode-Session-Id");
        return UUID.fromString(id).toString();
    }
    private static PocketAgent.Turn ask(PocketAgent a,String title,String q,WatchMoment clip,String reply,ReplyTransport net)throws Exception{
        ProviderCheck.replies.add(ProviderCheck.answer(reply));
        var t=a.reply(title,q,null,null,null,null,q.isEmpty(),net,()->true,clip);
        assert ProviderCheck.replies.isEmpty():"fixture reply not consumed";
        if(!t.spoken.equals("安静")){
            String user=q.isEmpty()?null:q;
            if(clip==null)a.remember(title,user,t.transcript,t.seen,t.performance);
            else a.heardWhileWatching(clip,user,t.transcript,t.performance,null);
        }
        return t;
    }
    private static ReplyTransport net(){return new ReplyTransport(false,false);}
    private static String msgs()throws Exception{return last().getJSONArray("messages").toString();}
    private static String recalled()throws Exception{
        JSONArray messages=last().getJSONArray("messages");
        JSONObject tool=messages.getJSONObject(messages.length()-1);
        assert tool.getString("tool_call_id").equals("t_recall");
        return tool.getString("content");
    }
    private static void sparseDialogue(PocketAgent a,ProviderCheck host)throws Exception{
        var saves=new PlaySessions(host);
        String title="青瓦镇",run=saves.current(title);
        for(int i=0;i<50;i++)saves.append(title,run,"约在桥头"+i,"倾听","第"+i+"座桥。","旧路牌");
        for(int i=0;i<128;i++)saves.append(title,run,"","倾听","","路灯第"+i+"盏");
        Backlog.barrier();
        a.reset();
        ask(a,title,"我们约在哪？",null,"桥头。",net());
        var messages=last().getJSONArray("messages");
        int pairs=0;
        for(Object item:messages){
            JSONObject m=(JSONObject)item;
            if("assistant".equals(m.getString("role"))){
                assert new JSONObject(m.getString("content")).getString("line").equals("第"+pairs+"座桥。");
                pairs++;
            }
        }
        assert pairs==50:"after 128 silent observations: "+pairs+" of 50 delivered replies";
        assert msgs().contains("路灯第78盏")&&msgs().contains("路灯第127盏")&&!msgs().contains("路灯第77盏");
        ask(a,title,"",null,"{\"line\":\"\",\"mood\":\"安静\"}",new ReplyTransport(true,false));
        assert !msgs().contains("桥头"):"player speech in an automatic observation";

        var now=new WatchMoment(false,"码头","ferry",15001,true,1,"","");
        var later=new WatchMoment(false,"码头","ferry",15002,true,1,"","");
        var other=new WatchMoment(false,"码头","pier",15001,true,1,"","");
        run=saves.current(now.title);
        saves.append(now.title,run,"谁在划船？","倾听","白鹭。",now.stamp());
        saves.append(now.title,run,"后来呢？","倾听","靠岸啦。",later.stamp());
        saves.append(now.title,run,"另一集呢？","倾听","在赶海。",other.stamp());
        for(int i=0;i<128;i++)saves.append(now.title,run,"","倾听","",WatchMemory.note(other,true,"浪花"+i));
        saves.append(now.title,run,"还有谁？","倾听","乌鸦。",now.stamp());
        Backlog.barrier();
        ask(a,now.title,"刚才呢？",now,"两只鸟。",net());
        String packet=msgs();
        assert packet.contains("白鹭")&&packet.indexOf("白鹭")<packet.indexOf("乌鸦"):"older visible episode turn lost";
        assert !packet.contains("靠岸")&&!packet.contains("赶海")&&!packet.contains("浪花"):"wrong episode or time";
        // Explicit recall can find a different item in this viewing journal.
        // Looking up the current item must not expand into that item or our future.
        ProviderCheck.replies.add(call("recall","query","划船"));
        ask(a,now.title,"第一幕呢？",now,"嗯。",net());
        assert recalled().contains("白鹭")&&!recalled().contains("靠岸")&&!recalled().contains("赶海");
        ProviderCheck.replies.add(call("recall","query","另一集"));
        ask(a,now.title,"之前看过的呢？",now,"嗯。",net());
        assert recalled().contains("赶海")&&!recalled().contains("靠岸")&&!recalled().contains("乌鸦");
        System.out.println("PASS after 128 silent observations: "+pairs+" of 50 delivered replies, ambient privacy, episode and millisecond isolation");
    }
    private static void monthAway(PocketAgent a,ProviderCheck host,String[] args)throws Exception{
        String game="雪地车行",other="海边车行",topic="翻车暗号",name="倒栽葱";
        var saves=new PlaySessions(host);
        String run=saves.current(game);
        ask(a,game,topic+"就叫"+name+"吧。",null,"好！",net());
        for(int i=0;i<6;i++)saves.append(game,run,"","倾听","","看台"+i);
        ask(a,game,"改了，叫仰泳停车。",null,"{\"line\":\"这才贴切。\",\"mood\":\"开心\"}",net());
        for(int i=0;i<55;i++)saves.append(game,run,"下一圈"+i,"倾听","跑完"+i,"");
        Backlog.barrier();

        // Keep the production rows, age just the fixture journal. Advancing
        // elapsedRealtime alone doesn't change either AIRI or the journal clock.
        host.ageJournal(game,run,63,31);
        saves.save(game,run,"{\"turns\":[]}");
        assert saves.action(game,"new","");
        saves.append(game,saves.current(game),topic,"倾听","隔壁存档","");
        saves.append(other,saves.current(other),topic,"倾听","海边存档","");
        assert saves.action(game,"resume",run);
        Backlog.barrier();
        try(var restarted=new SessionBridge(Path.of(args[0]),args[1])){
            var reopened=new PocketAgent(host,restarted.airi);
            int start=ProviderCheck.sent.size();
            // The scripted query uses only the player's words, never the answer.
            ProviderCheck.replies.add(call("recall","query",topic));
            ask(reopened,game,"咱俩的翻车暗号后来改成什么了？",null,"嗯。",net());
            assert ProviderCheck.sent.size()==start+2;
            JSONObject prompt=ProviderCheck.sent.get(start).packet();
            String before=prompt.getJSONArray("messages").toString();
            assert before.contains("跑完54")&&before.contains("距上次和朋友接话 31 天");
            assert !before.contains(name)&&!before.contains("仰泳停车"):"answer already in the current window";
            String tool=recalled();
            if(System.getProperty("session.trace")!=null){
                Path dir=Files.createDirectories(Path.of(System.getProperty("session.trace"),"windows"));
                Files.writeString(dir.resolve("month-before.packet.json"),prompt.toString());
                Files.writeString(dir.resolve("month-recalled.packet.json"),last().toString());
            }
            assert tool.contains(name)&&tool.indexOf("仰泳停车")>tool.indexOf(name)&&tool.contains("开心"):tool;
            assert !msgs().contains("隔壁存档")&&!msgs().contains("海边存档");
            ProviderCheck.replies.add(call("recall","query",topic));
            ask(reopened,other,"这里的翻车暗号呢？",null,"嗯。",net());
            assert recalled().contains("海边存档")&&!msgs().contains("仰泳停车");
        }
        System.out.println("PASS 31 days, 55 intervening exchanges, AIRI restart, corrected joke in tool receipt only, game and save isolation");
    }
    private static void windows(PocketAgent a)throws Exception{
        String path=System.getProperty("session.trace");
        for(int i=0;i<3;i++){
            String title=new String[]{"灰鹿谷","河堤","列车站"}[i];
            ask(a,title,"试试看",null,"好。",net());
            for(int j=0;j<60;j++)a.remember(title,"交换信物"+j,"倾听|这一块给你"+j,"信物"+j);
            ask(a,title,"后来呢？",null,"还有呢。",net());
            String visible=msgs();
            assert visible.contains("交换信物59")&&!visible.contains("交换信物0")&&!visible.contains("交换信物9\""):title;
            JSONObject full=last();
            ask(a,title,"",null,"{\"line\":\"\",\"mood\":\"安静\"}",new ReplyTransport(true,false));
            assert !msgs().contains("交换信物59"):"private speech in ambient turn";
            if(path!=null){
                Path dir=Files.createDirectories(Path.of(path,"windows"));
                Files.writeString(dir.resolve(i+"-all.packet.json"),full.toString());
                Files.writeString(dir.resolve(i+"-seen.packet.json"),last().toString());
            }
            ProviderCheck.replies.add(call("recall","query","交换信物0"));
            ask(a,title,"一开始呢？",null,"在这。",net());
            assert msgs().contains("交换信物0"):"early turn missing from recall";
        }
    }
    private static String refused(PocketAgent a,ReplyTransport request)throws Exception{
        try{
            a.reply("风铃岛","原话保留",null,null,null,null,false,request,()->true);
            throw new AssertionError("missing quota notice");
        }catch(PocketAgent.Notice expected){return PocketAgent.publicMessage(expected);}
    }
    private static void pause(PocketAgent a)throws Exception{
        var reset=java.time.Instant.now().plusSeconds(3600);
        ProviderCheck.refusal="{\"error\":\"private_marker, window resets at "+reset+".\"}";
        ProviderCheck.retryAfter=null;
        ProviderCheck.codes.add(429);
        var first=net();
        String message=refused(a,first);
        assert first.status==429&&first.retrySeconds>3500&&first.retrySeconds<=3600;
        assert message.matches(".*\\d\\d:\\d\\d.*")&&!message.contains("private_marker");
        int count=ProviderCheck.sent.size();
        var clip=new WatchMoment(true,"剧院","episode",21000,true,1,"","");
        assert a.reply(clip.title,"",null,null,null,null,true,new ReplyTransport(true,false),()->true,clip)==PocketAgent.SKIP;
        var repeat=net();
        assert refused(a,repeat).contains("预计")&&repeat.status==0&&repeat.retrySeconds>0;
        assert ProviderCheck.sent.size()==count;
        ProviderCheck.changeConnection();
        assert a.retryIn(true)==0;
        ask(a,"风铃岛","换好了",null,"回来啦。",net());
        assert !msgs().contains("原话保留");

        ProviderCheck.retryAfter="60";
        ProviderCheck.codes.add(429);
        var server=net();
        refused(a,server);
        assert server.retrySeconds==60;
        SessionHost.now+=60001;
        assert a.retryIn(false)==0;
        ProviderCheck.refusal="private_marker window resets at 2099-01-01T00:00:00Z.";
        ProviderCheck.retryAfter=null;
        ProviderCheck.codes.add(429);
        assert !refused(a,net()).contains("private_marker")&&a.retryIn(false)==0&&a.retryIn(true)>0;
        ProviderCheck.retryAfter="1";
        ProviderCheck.codes.add(429);
        var retry=net();
        ask(a,"风铃岛","再试一下",null,"嗯。",retry);
        assert retry.retriedStatus==429&&a.retryIn(true)==0;
        // Simulate a player replacing the question as the short retry starts.
        var interrupted=net();
        ProviderCheck.codes.add(429);
        assert a.reply("风铃岛","打断",null,null,null,null,false,interrupted,
            ()->interrupted.retriedStatus==0)==PocketAgent.SKIP;
        a.cancel();
        int attempts=ProviderCheck.sent.size();
        assert interrupted.retriedStatus==429&&a.retryIn(false)>0;
        refused(a,net());
        assert ProviderCheck.sent.size()==attempts;
        SessionHost.now+=1001;
        assert a.retryIn(false)==0;
        ProviderCheck.refusal="";
    }
    public static void main(String[] args)throws Exception{
        ProviderCheck.offline();
        try(var bridge=new SessionBridge(Path.of(args[0]),args[1])){
            ProviderCheck host=new ProviderCheck();
            PocketAgent a=new PocketAgent(host,bridge.airi);
            var blank=net();
            ProviderCheck.replies.add(ProviderCheck.answer(""));
            ask(a,"船厂","在哪儿？",null,"船坞。",blank);
            assert blank.retriedEmpty;
            var partial=new JSONObject(call("remember","line","不该写入"));
            partial.getJSONArray("choices").getJSONObject(0).put("finish_reason","length")
                .getJSONObject("message").getJSONArray("tool_calls").getJSONObject(0)
                .getJSONObject("function").put("arguments","{");
            ProviderCheck.replies.add(call("progress","line","船厂开门了。"));
            ProviderCheck.replies.add(partial.toString());
            var interrupted=net();
            interrupted.events=(kind,text,mood)->{};
            var lastSpoken=a.reply("船厂","现在呢？",null,null,null,null,false,interrupted,()->true);
            assert lastSpoken.spoken.endsWith("|船厂开门了。")&&!interrupted.tools().contains("remember");
            assert lastSpoken.transcript.equals(lastSpoken.spoken):"duplicate promoted progress";
            a.cancel();
            ask(a,"船厂","我回来啦",null,"嗨。",net());
            assert !msgs().contains("船厂开门了。"):"progress survived a cancelled delivery";
            var over=net();
            over.origin="玩家语音";
            over.mic=new ReplyTransport.Mic(1,2,false,4,17);
            ask(a,"船厂","刚才那个呢？",null,"旁边那艘。",over);
            assert msgs().contains("插话时机")&&msgs().contains("4 / 17")&&msgs().contains("玩家语音");
            ask(a,"船厂","哪边？",null,"左边。",net());
            assert !msgs().contains("插话时机"):"interruption leaked into a later prompt";
            String book="屋檐下",request="念一下上一句",quote="我来守门。";
            var reading=net();
            reading.readPage=ReplyTransport.ReadPage.PREVIOUS;
            ProviderCheck.replies.add(ProviderCheck.answer(quote));
            var page=a.reply(book,request,new byte[]{1,2,3},null,null,null,false,reading,()->true);
            assert msgs().contains("上一页截图")&&msgs().contains("AQID");
            a.reading(book,request,page);
            Backlog.barrier();
            var row=new JSONObject(a.dialoguePage(book,null,0,1,null,()->false)).getJSONArray("rows").getJSONObject(0);
            assert row.getBoolean("reading")&&quote.equals(row.getString("answer"));
            ask(a,book,"谁说的？",null,"门卫。",net());
            assert msgs().contains(quote);
            for(Object msg:last().getJSONArray("messages"))
                assert !"assistant".equals(((JSONObject)msg).getString("role")):"screen quote attributed to JIngy";
            String label="药水铺",potion="力量定成 21。";
            var wrapped=ask(a,label,"它加多少？",null,
                "<FINISH>\n{\"line\":\""+potion+"\",\"mood\":\"讲解\",\"cue\":3,\"intensity\":2,\"beats\":[]}\n</FINISH>",net());
            assert wrapped.spoken.equals("讲解|"+potion)&&wrapped.performance.cue==3:wrapped.spoken;
            Backlog.barrier();
            var textOnly=ask(a,label,"那在哪买？",null,"{\"line\":\"城门口。\",\"seen\":\"网页价格五枚金币\"}",net());
            assert msgs().contains(potion)&&!msgs().contains("<FINISH>"):msgs();
            a.observe(label,textOnly);
            Backlog.barrier();
            ask(a,label,"我刚问过啥？",null,"问店在哪。",net());
            assert msgs().contains("城门口。")&&!msgs().contains("网页价格五枚金币"):msgs();
            String shop=conversation();
            String game="风铃岛",q="他说「别说话」，你觉得呢？";
            var t=ask(a,game,q,null,"这回我想听你的。",net());
            String island=conversation();
            assert !island.equals(shop):"game switch kept the network session";
            assert t.spoken.endsWith("这回我想听你的。"):t.spoken;
            assert last().getJSONArray("tools").length()>=8;
            List<String> events=new ArrayList<>();
            var net=net();
            net.events=(kind,text,mood)->events.add(kind+"/"+text);
            ProviderCheck.replies.add(call("progress","line","她把船票折起来了。"));
            ProviderCheck.replies.add(call("remember","line","我们管这班船叫海盐号"));
            t=ask(a,game,q,null,"{\"mood\":\"惊讶\",\"line\":\"她还藏了一张。\",\"cue\":7}",net);
            assert t.performance.cue==7&&t.spoken.equals("惊讶|她还藏了一张。"):t.spoken;
            assert msgs().contains("这回我想听你的。")&&msgs().contains("t_progress")&&msgs().contains("已记下");
            assert events.contains("agentProgress/她把船票折起来了。"):events;
            assert conversation().equals(island):"tool follow-up lost the network session";
            Backlog.barrier();
            t=ask(a,game,"咦？",null,"被逮到了。\n\n{\"line\":\"被逮到了。\",\"mood\":\"心虚躲闪\",\"cue\":14,\"seen\":[]}",net());
            assert t.spoken.equals("吐槽|被逮到了。")&&t.performance.cue==14&&t.seen.isEmpty():t.spoken;
            assert msgs().contains("她把船票折起来了。 她还藏了一张。"):msgs();
            a.reset();
            ask(a,game,"叫什么？",null,"海盐号！",net());
            assert !conversation().equals(island):"reset kept the network session";
            assert msgs().contains("我们管这班船叫海盐号")&&msgs().contains("她还藏了一张。");
            var restored=last().getJSONArray("messages");
            var caption=new JSONObject(restored.getJSONObject(restored.length()-2).getString("content"));
            assert caption.getString("line").equals("被逮到了。")&&caption.getString("mood").equals("吐槽");
            assert caption.getInt("cue")==14&&caption.getInt("intensity")==2:caption;
            t=ask(a,game,"你确定吗？",null,"{\"line\":\"刚才我看岔了。\",\"mood\":\"吐槽\",\"routine\":\"我猜反了\"}",net());
            assert t.performance.routine.getJSONArray("steps").length()==3;
            Backlog.barrier();
            a.reset();
            t=ask(a,game,"先别出声。",null,"{\"line\":\"\",\"routine\":\"默默扶额\"}",net());
            assert t.spoken.equals("安静")&&t.performance.routine.getString("name").equals("默默扶额");
            var active=last().getJSONArray("messages");
            var directed=new JSONObject(active.getJSONObject(active.length()-2).getString("content"));
            assert directed.getString("routine").equals("我猜反了")&&!directed.has("cue")&&!directed.has("steps"):directed;
            ask(a,"野鹤","叫什么？",null,"哪一个？",net());
            assert !msgs().contains("海盐号");
            t=ask(a,game,"",null,"{\"line\":\"\",\"mood\":\"安静\"}",new ReplyTransport(true,false));
            assert "安静".equals(t.spoken):t.spoken;
            t=ask(a,game,"",null,"{\"mood\":\"吐槽\",\"line\":\"船还没开呢。\"}",new ReplyTransport(true,false));
            assert "吐槽|船还没开呢。".equals(t.spoken):t.spoken;
            try(var feed=new BiliFeed((path,until)->"")){
                String id="BV0000000001";
                feed.playerWindow(id,1,7,22,20000,true,null,
                    new long[]{4000,19950,20050},new String[]{"那条河涨水了","好险","次日天晴"});
                var now=new WatchMoment(false,"河边","river",20000,true,1,feed.atPlayer(id,1,7,22,20000));
                ask(a,now.title,"眼下呢？",now,"好险。",net());
                String body=last().getJSONArray("messages").getJSONObject(1).getString("content");
                assert body.contains("\"此刻弹幕\":\"好险\"")&&!body.contains("次日天晴"):body;
                var after=new WatchMoment(false,"河边","river",26000,true,1,feed.atPlayer(id,1,7,22,26000));
                var frames=new WatchFrames();
                frames.noticed(now,1000);
                ask(a,now.title,"那一句呢？",frames.recentAudience(after,1500),"我刚念过了。",net());
                assert msgs().contains("上一轮对话")&&msgs().contains("00:20"):msgs();
                var prior=after.withReactions("19950ms 弹幕 \"好险\"");
                var said=new JSONArray().put(new JSONArray().put(0).put("眼下呢？").put("好险。").put(now.stamp()));
                assert WatchMemory.quotation(prior,said).getString("小鲸复述").equals("好险");
                said.getJSONArray(0).put(2,"“好险”——它差点掉下去。");
                assert WatchMemory.quotation(prior,said).getString("小鲸复述").equals("好险");
                said.getJSONArray(0).put(2,"刚才有人说：「好险」");
                assert WatchMemory.quotation(prior,said).getString("小鲸复述").equals("好险");
                assert WatchMemory.quotation(after.withReactions("20030ms 弹幕 \"好险\""),said)==null;
                assert WatchMemory.quotation(new WatchMoment(false,"河边","other",26000,true,1,"","")
                    .withReactions(prior.reactions),said)==null;
                said.getJSONArray(0).put(2,"还好险些没掉下去。");
                assert WatchMemory.quotation(prior,said)==null;
                var lines=after.withReactions("19950ms 弹幕 \"好险\"\n19950ms 弹幕 \"起飞了\"");
                said.getJSONArray(0).put(2,"「起飞了」——有人说得挺准。");
                said.put(new JSONArray().put(1).put("在说什么？").put("好险——刚才差点掉了。").put(after.stamp()));
                assert WatchMemory.quotation(lines,said).getString("小鲸复述").equals("起飞了");
                said.getJSONArray(1).put(3,now.stamp()); // same paused frame
                assert WatchMemory.quotation(lines,said).getString("小鲸复述").equals("起飞了");
                assert WatchMemory.quotation(after.withReactions("19950ms 弹幕 \"起飞了\"\n20000ms 弹幕 \"好险\""),said)
                    .getString("小鲸复述").equals("好险");
            }
            var openVideo=new WatchMoment(false,"窗边","window",42000,true,1,"镜子动了","树影");
            var afterSpeech=net();
            afterSpeech.origin="玩家语音";
            afterSpeech.mic=new ReplyTransport.Mic(2,3,false,5,17);
            afterSpeech.previousPosition=43120;afterSpeech.imagePosition=44980;
            ProviderCheck.replies.add(ProviderCheck.answer("我再瞧一眼。"));
            a.reply(openVideo.title,"刚才什么动了？",new byte[]{4,5,6},new byte[]{1,2,3},null,null,
                    false,afterSpeech,()->true,openVideo);
            String prompt=msgs();
            assert prompt.contains("开口后补拍")&&prompt.contains("附图播放毫秒")&&prompt.contains("开口播放毫秒");
            assert prompt.contains("42000")&&prompt.contains("[43120,44980]")&&prompt.contains("镜子动了");
            assert prompt.contains("AQID")&&prompt.indexOf("BAUG")>prompt.indexOf("AQID");
            a.cancel();
            var film=new WatchMoment(true,"树梢","part1",48000,true,1,"那是旧钥匙","信封开了");
            ProviderCheck.replies.add(call("remember","line","盒子里有块徽章"));
            ProviderCheck.replies.add(call("progress","line","有一扇门。"));
            var watching=net();
            watching.events=(kind,text,mood)->events.add(kind+"/"+text);
            var door=ask(a,film.title,"这里呢？",film,"锁孔在后面。",watching);
            assert door.spoken.endsWith("|锁孔在后面。")&&!door.spoken.contains("一扇门");
            assert msgs().contains("那是旧钥匙")&&msgs().contains("信封开了")&&!msgs().contains("海盐号");
            ask(a,film.title,"还有什么？",film,"看见了。",net());
            assert msgs().contains("有一扇门。 锁孔在后面。")&&msgs().contains("盒子里有块徽章");
            String quiet="{\"line\":\"\",\"mood\":\"安静\"}";
            ProviderCheck.replies.add(call("remember","line","树枝上有只纸鹤"));
            ask(a,film.title,"",film,quiet,new ReplyTransport(true,false));
            assert !msgs().contains("盒子里有块徽章"):"foreground note in ambient scene";
            ProviderCheck.replies.add(call("recall","query",""));
            ask(a,film.title,"",film,quiet,new ReplyTransport(true,false));
            assert recalled().contains("树枝上有只纸鹤")&&!msgs().contains("盒子里有块徽章")
                    &&!msgs().contains("锁孔在后面"):"mixed private and public viewing notes";
            ProviderCheck.replies.add(call("recall","query","徽章"));
            ask(a,film.title,"刚才记下什么了？",film,"看到了。",net());
            assert recalled().contains("盒子里有块徽章"):"owner could no longer recall the note";
            var earlier=new WatchMoment(true,"树梢","part1",22000,true,1,"木盒","");
            ProviderCheck.replies.add(call("recall","query","徽章"));
            ask(a,earlier.title,"这里呢？",earlier,"木盒。",net());
            assert !msgs().contains("锁孔在后面")&&!msgs().contains("盒子里有块徽章")&&!msgs().contains("有一扇门。");
            // Stale completion must neither be spoken nor enter later recall.
            ProviderCheck.revoke=true;
            ProviderCheck.replies.add(ProviderCheck.answer("这是过期回答"));
            assert a.reply(game,"旧的",null,null,null,null,false,net(),()->true)==PocketAgent.SKIP;
            ProviderCheck.revoke=false;
            ProviderCheck.replies.clear();
            ask(a,game,"新的",null,"我在。",net());
            assert !msgs().contains("过期回答");
            windows(a);
            sparseDialogue(a,host);
            monthAway(a,host,args);
            pause(a);
            System.out.println("PASS rate limit recovery, one short retry, local deadline, account changes and draft isolation");
            System.out.println("PASS AIRI native round trips, 8 tools advertised, progress, quiet/speak, recall, rewind, isolation, cancellation, 3 x 60 turns");
        }
    }
}
