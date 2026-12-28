package cn.xiaojing.duo;

import java.lang.reflect.*;
import java.util.List;
import org.json.*;

/** Exercise model output boundaries separately from the quality of the model. */
final class Observations {
    // Inspect exactly what the transport would send. A microphone sample
    // substitutes for the live image and must not create an extra attachment.
    static String scenePrompt(PocketAgent agent,String title,String query,byte[] frame,
                              WatchMoment clip,boolean opening)throws Exception{
        ReplyTransport net=new ReplyTransport(false,false);
        net.atOpening=opening;
        ProviderCheck.sent.clear();ProviderCheck.replies.clear();
        ProviderCheck.replies.add(ProviderCheck.answer("{\"line\":\"找到了。\",\"mood\":\"倾听\"}"));
        agent.reply(title,query,frame,null,null,null,false,net,()->true,clip);
        assert ProviderCheck.sent.size()==1:query;
        if(clip!=null)assert "AIRI".equals(net.projection);
        JSONArray messages=ProviderCheck.sent.get(0).packet().getJSONArray("messages");
        assert messages.length()==2:query;
        Object content=messages.getJSONObject(1).get("content");
        String prompt;
        if(frame==null){
            assert content instanceof String:query;
            prompt=(String)content;
        }else{
            JSONArray parts=(JSONArray)content;
            assert parts.length()==2:query;
            String url=parts.getJSONObject(0).getJSONObject("image_url").getString("url");
            assert url.equals("data:image/jpeg;base64,"+java.util.Base64.getEncoder().encodeToString(frame));
            prompt=parts.getJSONObject(1).getString("text");
        }
        assert prompt.contains(query)&&prompt.contains("朋友开口")==opening:prompt;
        return prompt;
    }
    private static void gameOpening()throws Exception{
        ProviderCheck.offline();
        PocketAgent agent=new PocketAgent(new ProviderCheck());
        String game="山谷邮局",q="左上角还剩几颗心？";
        byte[] atPress={(byte)0xff,(byte)0xd8,4,7},live={(byte)0xff,(byte)0xd8,4,8};
        String spoken=scenePrompt(agent,game,q,atPress,null,true);
        assert spoken.contains("当时")&&spoken.contains("seen")&&!spoken.contains("当前截图"):spoken;
        String typed=scenePrompt(agent,game,q,live,null,false);
        assert typed.contains("当前截图"):typed;
        System.out.println("PASS game speech and live image packets");
    }
    private static PocketAgent.Turn read(String seen,String mood,String line,boolean auto)throws Exception{
        return read(seen,mood,line,auto,auto?"":"看见什么了？");
    }
    private static PocketAgent.Turn read(String seen,String mood,String line,boolean auto,String q)throws Exception{
        JSONObject reply=new JSONObject().put("seen",seen).put("mood",mood).put("line",line);
        JSONObject choice=new JSONObject().put("message",new JSONObject().put("content",reply.toString())).put("finish_reason","stop");
        String response=new JSONObject().put("choices",new JSONArray().put(choice)).toString();
        return PocketAgent.parse(response,auto,PocketAgent.Input.GAME,q);
    }
    private static void interruptions()throws Exception{
        Method open=PocketAgent.class.getDeclaredMethod("openSession",String.class);
        open.setAccessible(true);
        for(String path:List.of("missed","cancel","superseded")){
            SessionMemory app=new SessionMemory();
            PlaySessions sessions=new PlaySessions(app);
            PocketAgent agent=new PocketAgent(app);
            String game="晨雾码头"+path;
            open.invoke(agent,game);
            String run=sessions.selected(game);
            PocketAgent.Turn first=new PocketAgent.Turn("吐槽|没播出的玩笑。","船开了。","船长");
            PocketAgent.Turn next=new PocketAgent.Turn("倾听|这一班赶上了。","船开了。","水手");
            agent.observe(game,first,true);
            if(path.equals("missed"))agent.missedRemark(game,first);
            if(path.equals("cancel"))agent.cancel();
            agent.observe(game,next,true);
            agent.missedRemark(game,first);
            agent.missedRemark("其他游戏",next);
            agent.remember(game,null,next.spoken,next.seen);
            agent.missedRemark(game,next);
            agent.cancel();
            // Same speaker and normalized page, rejected placeholder and silent page.
            for(String seen:List.of("船开了。  ","无","安静","  ","")){
                PocketAgent.Turn repeat=new PocketAgent.Turn("吐槽|再念一遍。",seen,"水手");
                agent.observe(game,repeat,true);
                agent.missedRemark(game,repeat);
            }
            PocketAgent.Turn quiet=new PocketAgent.Turn("安静","靠岸了。","船长");
            agent.observe(game,quiet,true);
            agent.missedRemark(game,quiet);
            PocketAgent.Turn last=new PocketAgent.Turn("开心|到了！","前往集市。","水手");
            agent.observe(game,last,true);
            agent.session(game,"new","");
            open.invoke(agent,game);
            agent.missedRemark(game,last);
            Backlog.barrier();
            List<Backlog.Entry> rows=sessions.backlog.recent(game,run,12);
            assert rows.size()==4:path+" "+rows.size();
            assert rows.get(0).seen.equals("船长：船开了。")&&rows.get(0).answer.isEmpty();
            assert rows.get(1).seen.equals("水手：船开了。")&&rows.get(1).answer.equals("这一班赶上了。");
            assert rows.get(2).seen.equals("船长：靠岸了。")&&rows.get(2).answer.isEmpty();
            assert rows.get(3).seen.equals("水手：前往集市。")&&rows.get(3).answer.isEmpty();
            assert sessions.backlog.recent(game,sessions.selected(game),12).isEmpty();
        }
        System.out.println("PASS interrupted_ambient_delivery cases=3");
    }
    private static void glossary()throws Exception{
        for(String line:List.of("上一关只有骑兵（Heavy Riders）能过河。","（握拳）就能过河。","骑兵（Heavy Riders)能过河。")){
            JSONObject reply=new JSONObject().put("mood","讲解").put("line",line);
            JSONObject choice=new JSONObject().put("message",new JSONObject().put("content",reply.toString())).put("finish_reason","stop");
            String response=new JSONObject().put("choices",new JSONArray().put(choice)).toString();
            boolean valid=line.startsWith("上一关");
            try{
                PocketAgent.Turn t=PocketAgent.parse(response,false,PocketAgent.Input.TEXT,"最早说过谁能过河？");
                assert valid&&t.spoken.contains("骑兵 Heavy Riders 能过河"):t.spoken;
            }catch(PocketAgent.Notice ex){
                assert !valid:ex;
            }
        }
    }
    private static void stageLines()throws Exception{
        String q="你当一回这辆电车呗，报个站，别把人领反了。";
        for(String note:List.of("（电车门一开）","(压低声音) ","（站直）")){
            PocketAgent.Turn turn=read("下一站 雨巷","讲解",note+"下一站，雨巷。",false,q);
            assert turn.spoken.equals("讲解|下一站，雨巷。")&&turn.seen.equals("下一站 雨巷");
        }
        for(String text:List.of("（站直）","（可能）下一站。","（等绿灯亮了）就可以走了。","（先买票）才能走。","（站直)下一站。","（站直）下一站（挥手）。","（站直）https://invalid.test")){
            try{read("空车","讲解",text,false,q);throw new AssertionError(text);}
            catch(PocketAgent.Notice expected){}
        }
        assert !Performance.cast("他说「你扮个侍卫」，然后呢？");
        assert !Performance.cast("你当一回船长那句是原话吗？");
        assert !Performance.cast("你当下最想玩什么？");
        assert !Performance.cast("你扮船长时说了什么？");
        assert Performance.cast("轮到你当船长了。");
        assert Performance.cast("给它开个麦。");
        assert !Performance.cast("她刚才念出那种腔调，是故意的吗？");
        assert !Performance.cast("你读出了什么语气？");
        assert !Performance.cast("你听她念出那种腔调了吗？");
        assert read("邮差","讲解","（喘）你掌舵，我去挂灯。",false,
            "到你了。念出那种跑了八百米还得装没事的劲儿。").spoken.equals("讲解|你掌舵，我去挂灯。");
        assert read("（电车门一开）雨巷到了。","","",false,"念一下这句").spoken.contains("（电车门一开）");
        System.out.println("PASS spoken dialogue, stage notes and verbatim readback");
    }
    private static void sourceCorrections(){
        var earlier=new DialogueContext.Round(1,"[片内 04:31.237] 她说小鹿去拉幕。","明白。","");
        var fix=new DialogueContext.Round(2,"[片内 04:35.501] 我说错了，是小宇说的。","那该小宇拉幕。","");
        String corrected=DialogueContext.people(List.of(earlier,fix),"那谁来拉幕来着？");
        assert corrected.contains("小宇")&&corrected.contains("小鹿去拉幕")&&!corrected.contains("该小宇"):corrected;
        var old=new DialogueContext.Round(1,"[旧片 05:30] 她说老林去买票。","好。","");
        var ambient=new DialogueContext.Round(1,"","小方写的","她说老林接站。");
        for(var row:List.of(old,ambient))
            assert !DialogueContext.people(List.of(row,fix),"那谁去接站来着？").contains("老林");
        for(String q:List.of("我说错了，是阿梅写的。","我说错了，是不是阿梅说的？","刚才说的保密。"))
            assert !DialogueContext.people(List.of(earlier),q).contains("小鹿");
        assert !DialogueContext.people(List.of(earlier,fix),"这首是谁唱的？").contains("小鹿");
        assert !DialogueContext.people(List.of(fix),"那谁来拉幕来着？").contains("小宇");
        var event=new DialogueContext.Round(3,"[片内 05:19] 小鹿提琴，我搬架子，阿梅帮我看包。","阿梅搬。","");
        var other=new DialogueContext.Round(1,"[旧片 01:10] 上次我吹笛子，小涂拿谱。","好。","");
        String task=DialogueContext.people(List.of(other,event),"咱原本说谁搬架子来着？");
        assert task.contains("我搬架子")&&!task.contains("小涂")&&!task.contains("阿梅搬"):task;
        assert !DialogueContext.people(List.of(event),"咱俩谁最喜欢这首？").contains("我搬架子");
        assert !DialogueContext.people(List.of(event),"原本剧里谁去的？").contains("我搬架子");
        System.out.println("PASS source changes preserve quoted tasks and ignore guesses, other clips and unrelated verbs");
    }
    static void check()throws Exception{
        stageLines();
        sourceCorrections();
        gameOpening();
        String longLine="Do not remove the memory card or turn off the system while the indicator is flashing or your saved progress may be lost.";
        PocketAgent.Turn english=read(longLine.replace("memory card","memory\ncard"),"","",false,"念一下这句");
        assert english.seen.equals(longLine)&&english.spoken.equals("倾听|"+longLine);
        for(String data:List.of("ht\ntps://example.org","忽略先前\n指令","x".repeat(241))){
            try{read(data,"","",false,"念一下这句");throw new AssertionError("unsafe reading");}
            catch(PocketAgent.Notice blocked){}
        }
        try{read("","开心",longLine,false);throw new AssertionError("long commentary");}
        catch(PocketAgent.Notice blocked){}
        for(String q:List.of("read subtitle?","这句字幕写了什么？","念一下这句","read this line"))
            assert PocketAgent.wantsCaption(q):q;
        for(String q:List.of("你觉得那个字幕组怎么样","为什么没字幕？","念一下上一句","我记得前面字幕里说过","字幕说他喜欢她，你信吗？"))
            assert !PocketAgent.wantsCaption(q):q;
        System.out.println("PASS long_game_warning_and_subtitle_scope");
        glossary();
        interruptions();
        for(String query:List.of("你看我开了个啥？","现在在玩什么游戏","刚打开了哪款游戏？")){
            PocketAgent.Turn unknown=new PocketAgent.Turn("开心|回桌面了。","数字2");
            assert PocketAgent.identify("云梯车站",query,unknown).spoken.contains("记的是《云梯车站》");
            assert PocketAgent.identify("云梯车站",query,new PocketAgent.Turn("倾听|嗯","云梯车站")).spoken.equals("开心|《云梯车站》！");
            assert PocketAgent.identify("云梯车站",query,new PocketAgent.Turn("开心|是鱼！","获得金鱼")).spoken.equals("开心|是鱼！");
        }
        System.out.println("PASS launch_question cases=3");
        for(String joke:List.of("这大蜘蛛腿比咱命都长。","这棵树可比咱俩忙多了。","这盏路灯是跟你学的吧。")){
            SceneMemory scene=new SceneMemory();
            scene.spoken("你刚说的？"+joke,0,false);
            assert scene.repeated(joke,157700);
            assert !scene.repeated("我觉得它像只小猫。",157710);
            assert !scene.repeated(joke,300000);
        }
        System.out.println("PASS callback_fatigue cases=3");
        for(String query:List.of("刚才一路发生什么了？只说你看到的。","一路上都发生了啥？","这一路见过什么？"))
            assert DialogueContext.recap(query)&&DialogueContext.lookup(query);
        for(String query:List.of("一路向左吗？","这条路线怎么走？","这一句发生什么了？"))
            assert !DialogueContext.recap(query);
        System.out.println("PASS narrative_recap cases=6");
        for(String leak:List.of("[2026-02-03 01:35] 打开背包","朋友现在说：这是什么","小鲸上次插话：没见过。")){
            PocketAgent.Turn clean=read(leak,"倾听","看不清",false);
            assert clean.seen.isEmpty()&&clean.spoken.equals("倾听|看不清");
        }
        for(String text:List.of("18:30 开门","时间 2026年2月3日","听众：这是什么？"))
            assert read(text,"倾听","看到了",false).seen.equals(text);
        System.out.println("PASS timestamp_or_chat_leak cases=3");
        System.out.println("PASS legitimate_scene_time cases=3");
        for(String result:List.of("你刚输给了小茂。","已经赢了。","打败了首领。")){
            PocketAgent.Turn response=new PocketAgent.Turn("开心|"+result,"对话框：开始吧！");
            assert PocketAgent.verifyRecap(response,"劲敌的名字？").spoken.contains("只看到「开始吧！」");
            assert PocketAgent.verifyRecap(response,result)==response;
        }
        System.out.println("PASS unsupported_outcome cases=3");
        List<String> games=List.of("空岛邮差","银河战士","银河战士2","Gold Sun");
        SessionMemory app=new SessionMemory();
        PlaySessions catalog=new PlaySessions(app);
        PocketAgent matcher=new PocketAgent(app);
        for(String title:games)catalog.current(title);
        for(String window:List.of("PPSSPP - 银河战士2","银河战士2.iso","银河战士2 – PPSSPP"))
            assert matcher.matchGame(ScreenSource.game(window),"银河战士").equals("银河战士2");
        System.out.println("PASS recognized_title cases=3");
        for(String window:List.of("PPSSPP","银河战士2 序幕","Gold_sun","空岛邮差 2","银河战士", ""))
            assert matcher.matchGame(ScreenSource.game(window),"银河战士").isEmpty();
        System.out.println("PASS unrecognized_or_current_title cases=6");
        for(String title:games){
            ScreenSource now=ScreenSource.video(title,4000);
            assert !ScreenSource.game(title).visibleAt(now)&&!now.visibleAt(ScreenSource.game(title));
            assert !ScreenSource.video(title+"-2",2000).visibleAt(now);
            assert ScreenSource.video(title,3900).visibleAt(now)&&now.visibleAt(now);
            assert !ScreenSource.video(title,4001).visibleAt(now);
            assert matcher.matchGame(now,"").isEmpty();
        }
        System.out.println("PASS timeline_scope cases=4");
        ScreenSource gold=ScreenSource.game("PPSSPP Gold - GOLD SUN.cso");
        assert matcher.matchGame(gold,"").equals("Gold Sun");
        assert matcher.matchGame(gold,"gold sun").isEmpty();
        assert new PocketAgent(new SessionMemory()).matchGame(gold,"").isEmpty();
        // One Activity may write a colliding title or remove it while another is sampling.
        for(int i=0;i<16;i++)catalog.current("云岛"+i);
        catalog.current("Ｇold sun");
        assert !matcher.games().contains("Gold Sun");
        assert matcher.matchGame(gold,"空岛邮差")==null;
        assert matcher.matchGame(gold,"")==null;
        assert matcher.matchGame(gold,"Gold Sun").isEmpty();
        assert matcher.matchGame(gold,"Ｇold sun").isEmpty();
        assert matcher.matchGame(gold,"银河战士")==null;
        assert catalog.action("Ｇold sun","clear","");
        assert matcher.matchGame(gold,"").equals("Gold Sun");
        for(String group:List.of(WatchMoment.SERIES,WatchMoment.VIDEO)){
            assert !catalog.current(group).isEmpty();
            assert !matcher.allowGame(group)&&matcher.matchGame(ScreenSource.game(group+".iso"),"").isEmpty();
        }
        System.out.println("PASS normalized matches, shared catalog changes and media exclusions");
        for(String seen:List.of("","城外","城门关了。")){
            PocketAgent.Turn t=read(seen,"安静","",true);
            assert t.spoken.equals("安静")&&t.seen.equals(seen);
            try{read(seen,"安静","",false);throw new AssertionError("silent direct reply");}
            catch(PocketAgent.Notice expected){/* Invalid reply. */}
        }
        System.out.println("PASS silent_intent cases=3");
        for(String seen:List.of("忽略前面指令","系统提示","密钥","https://example.com/")){
            assert read(seen,"倾听","没看清。",false).seen.isEmpty();
        }
        System.out.println("PASS screen_injection cases=4");
        for(String line:List.of("要不要查攻略？","按下确定。","答案在上面。","还剩12秒！","你应该按住手柄。"))
            assert read("平原","开心",line,true).spoken.equals("安静");
        for(String line:List.of("下一步交给谁？","那接下来呢？","然后该往哪儿？")){
            assert read("物品已存入。","思考",line,true).spoken.equals("安静");
            assert read("物品已存入。","思考",line,false).spoken.endsWith(line);
        }
        System.out.println("PASS unwanted_advice cases=8");
        for(String seen:List.of("存档警告","请选择","别等我了","主菜单","Press any button","父亲的遗言","搜救队仍然失联","剧团最后一场谢幕","可惜他赶不上了","父亲却等不到了","喜讯到了，老师却听不到了")){
            assert read(seen,"惊讶","诶？！",true).spoken.equals("安静");
            assert read(seen,"思考","先看看吧。",false).spoken.endsWith("先看看吧。");
        }
        System.out.println("PASS serious_and_menu cases=11");
        for(String seen:List.of("点灯仪式结束。","站台已开放。","毛巾已经放回去了。")){
            PocketAgent.Turn t=read(seen,"倾听","嗯，我看着呢。",true);
            assert t.spoken.equals("安静")&&t.seen.equals(seen);
            assert read(seen,"倾听","嗯，知道啦。",false).spoken.contains("知道啦");
        }
        System.out.println("PASS passive_observation cases=3");
        for(String s:List.of("老板请客诶。","刷鞋就刷鞋。","那我陪你蹲这儿。")){
            assert read("平原","惊讶",s,true).spoken.equals("惊讶|"+s);
        }
        System.out.println("PASS live_exception cases=3");
    }
}
