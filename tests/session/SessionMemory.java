package cn.xiaojing.duo;
import java.nio.file.*;
import java.util.List;
import org.json.*;

/** Original three long campaigns. Script tool calls and answers only at the model boundary. */
final class SessionMemory {
    PocketAgent open(String title)throws Exception{
        PocketAgent a=new PocketAgent(host,new AiriSession(js->{}));
        var open=PocketAgent.class.getDeclaredMethod("openSession",String.class);
        open.setAccessible(true);
        open.invoke(a,title);
        return a;
    }
    final ProviderCheck host=new ProviderCheck();
    private static String[] scene(String[] g,int i){
        if(i==0)return new String[]{"","","任务：在"+g[1]+"等你"};
        if(i==1)return new String[]{g[2],"倾听|嗯，记下了。",""};
        if(i==194)return new String[]{"我把徽章叫"+g[3],"开心|记下了。",""};
        String location=g[4].split(" ")[(i-2)/24];
        int step=(i-2)%24/4;
        String phase=new String[]{"到达","探索","遭遇","重试","突破","休息"}[step];
        switch((i-2)%4){
            case 0:return new String[]{"","",location+" · "+phase};
            case 1:return new String[]{"我到达"+location+"的"+phase+"点","倾听|这次看清路了。",""};
            case 2:
                String q=new String[]{"你还记得最初约好在哪里等吗？","还记得我之前的打法吗？",
                    "上次的任务地点还记得吗？","之前我用的哪招来着？",
                    "最开始的剧情里说在哪儿等？","回想一下我们那会儿的操作。"}[step];
                return new String[]{q,step%2==0?"思考|在"+g[1]+"。":"倾听|你说过“"+g[2]+"”。",""};
            default:
                String[] prompts={"我先逛逛","我好像走错了","别给提示啊","再试一次","我打过了！","先歇会儿"};
                String[] answers={"倾听|看见好东西记得喊我。","思考|这地方是有点眼熟。","倾听|好。","倾听|我在。","开心|还真过了！","关心|嗯，手松一松。"};
                return new String[]{prompts[step],answers[step],""};
        }
    }
    public static void main(String... args)throws Exception{
        ProviderCheck.offline();
        try(var bridge=new SessionBridge(Path.of(args[0]),args[1])){
            new SessionMemory().campaigns(bridge);
        }
    }
    void campaigns(SessionBridge bridge)throws Exception{
        String[][] games={
            {"青松岭","古井","我用盾反打断冲锋","铁扇","山门 瀑布 剑阁 石林 天堑 山道 武场 云巅"},
            {"霞光赛道","老桥","我用手刹漂移过弯","银轮","海港 环岛 隧道 坡顶 发卡弯 碎石路 河岸 决赛圈"},
            {"空岛邮差","钟楼","我靠跳跃躲箭雨","海鸥","邮局 风车 浮桥 云谷 风眼 岩壁 尖塔 回廊"}};
        PlaySessions sessions=new PlaySessions(host);
        String output=System.getProperty("session.trace");
        for(String[] g:games){
            PocketAgent a=new PocketAgent(host,bridge.airi);
            String id=sessions.current(g[0]);
            try(var log=output==null?null:Files.newBufferedWriter(Path.of(output,g[0]+".jsonl"),java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
                for(int i=0;i<195;i++){
                    SessionHost.now+=32_000L;
                    if(i==98)a=new PocketAgent(host,bridge.airi);
                    String[] line=scene(g,i);
                    String previous=sessions.read(g[0]);
                    boolean auto=line[0].isEmpty();
                    ProviderCheck.sent.clear();
                    if(i>=2&&i<194&&(i-2)%4==2)
                        ProviderCheck.replies.add(AgentRoundTrip.call("recall","query",(i-2)%8==2?"等你":"我用 我靠"));
                    JSONObject result=new JSONObject().put("line",auto?"":line[1].substring(line[1].indexOf('|')+1))
                        .put("mood",auto?"安静":line[1].substring(0,line[1].indexOf('|'))).put("seen",line[2]);
                    ProviderCheck.replies.add(ProviderCheck.answer(result.toString()));
                    // Feed the scripted on-screen text through the caption input.
                    // A model response alone cannot establish an observation.
                    var answer=a.reply(g[0],line[0],null,null,null,auto?line[2]:null,auto,new ReplyTransport(auto,false),()->true);
                    assert ProviderCheck.replies.isEmpty();
                    var request=ProviderCheck.sent.get(ProviderCheck.sent.size()-1).packet();
                    String payload=request.toString();
                    if(i>=2&&i<194&&(i-2)%4==2){
                        String needed=(i-2)%8==2?g[1]:g[2];
                        assert payload.contains(needed):g[0]+" turn "+i+" missing "+needed;
                    }
                    for(String[] other:games)if(other!=g){
                        assert !payload.contains(other[2]);
                        assert !payload.contains(other[3]);
                    }
                    if(auto){
                        a.observe(g[0],answer,true);
                        bridge.airi.finish(null);
                    }else a.remember(g[0],line[0],answer.spoken);
                    if(log!=null){
                        JSONObject row=new JSONObject().put("source","synthetic").put("game",g[0]).put("run",id)
                            .put("turn",i+1).put("elapsedMs",i*32_000L).put("reopened",i==98)
                            .put("before",previous.isEmpty()?new JSONObject():new JSONObject(previous))
                            .put("request",request).put("question",line[0]).put("seen",line[2])
                            .put("scriptedAnswer",line[1]).put("after",new JSONObject(sessions.read(g[0])));
                        log.write(row.toString());log.newLine();
                    }
                }
            }
            // Sparse play should not incur capacity folds.
            assert a.folds()==0;
            Backlog.barrier();
            List<Backlog.Entry> rows=sessions.backlog.recent(g[0],id,512);
            assert rows.size()==195:rows.size();
            for(int i=0;i<rows.size();i++)assert rows.get(i).id==i+1;
            assert rows.get(0).seen.contains(g[1]);
            assert rows.get(194).question.contains(g[3]);
        }
        System.out.println("PASS 3 x 195 scripted turns, original campaign prompts, restart and recall");
    }
}
