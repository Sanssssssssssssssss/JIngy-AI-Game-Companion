package cn.xiaojing.duo;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Reboot the assistant, advance the clock and inspect real prompt packets with no network. */
public final class SessionMemory extends Context {
    private final Map<String,String> data = new HashMap<>();
    @Override public SharedPreferences getSharedPreferences(String group,int mode){
        ClassLoader loader=getClass().getClassLoader();
        return (SharedPreferences)Proxy.newProxyInstance(loader,new Class[]{SharedPreferences.class},(p,m,a)->{
            switch(m.getName()){
                case "getString":return data.getOrDefault(group+a[0],(String)a[1]);
                case "getLong":return Long.parseLong(data.getOrDefault(group+a[0],String.valueOf(a[1])));
                case "edit":return Proxy.newProxyInstance(loader,new Class[]{SharedPreferences.Editor.class},(e,f,v)->{
                    switch(f.getName()){
                        case "putLong":case "putString":data.put(group+v[0],String.valueOf(v[1]));return e;
                        case "remove":data.remove(group+v[0]);return e;
                        case "apply":return null;
                        default:throw new AssertionError(f);
                    }
                });
                default:throw new AssertionError(m);
            }
        });
    }

    private PocketAgent open(String game) throws Exception {
        PocketAgent agent=new PocketAgent(this);
        Method method=PocketAgent.class.getDeclaredMethod("openSession",String.class);
        method.setAccessible(true);
        method.invoke(agent,game);
        return agent;
    }
    private String packet(String game,String query,boolean ambient)throws Exception{
        PocketAgent agent=open(game);
        Method method=PocketAgent.class.getDeclaredMethod("dialogue",String.class,String.class,byte[].class,
                byte[].class,String.class,String.class,boolean.class,ReplyTransport.Probe.class,StringBuilder.class);
        method.setAccessible(true);
        JSONArray body=(JSONArray)method.invoke(agent,game,query,null,null,null,null,ambient,null,new StringBuilder());
        return body.toString();
    }
    private void testGames()throws Exception{
        String[][] titles={
            {"渡口","任务：在码头等你","我用盾反打断冲锋","船票管家"},
            {"渡口二","任务：找回罗盘","我用手刹漂移过弯","车轮饼"},
            {"渡口 二","目标：山顶会合","我靠跳跃躲箭雨","仓鼠特工"}};
        WhaleBook book=new WhaleBook(this);
        PlaySessions runs=new PlaySessions(this);
        for(String[] c:titles){
            PocketAgent agent=open(c[0]);
            agent.observe(c[0],new PocketAgent.Turn("安静",c[1]),true);
            agent.remember(c[0],c[2],"倾听|嗯，记下了。");
            assert book.react(c[0],"记住这个梗，"+c[3]).startsWith("开心|");
        }
        Backlog.barrier();
        assert new JSONArray(runs.games()).length()==titles.length;
        for(String[] c:titles){
            String title=c[0],id=runs.selected(title),first=runs.read(title);
            String active=new JSONArray(runs.list(title)).getJSONObject(0).getJSONObject("memory").toString();
            assert active.contains(c[1])&&active.contains(c[2]):active;
            for(String[] other:titles)if(c!=other){
                assert !runs.list(title).contains(other[1]);
                assert !book.read(title).contains(other[3]);
                assert runs.backlog.recent(title,runs.selected(other[0]),16).isEmpty();
                runs.action(title,"resume",runs.selected(other[0]));
                assert id.equals(runs.selected(title));
            }
            runs.action(title,"new","");
            String second=runs.selected(title);
            assert !second.equals(id)&&runs.read(title).isEmpty();
            runs.append(title,id,"旧回调","开心","误入新局","");
            runs.save(title,id,first);
            assert runs.read(title).isEmpty()&&runs.backlog.recent(title,second,5).isEmpty();
            String next=packet(title,"还记得我们之前的老梗吗？",false);
            assert next.contains(c[3])&&!next.contains(c[1])&&!next.contains(c[2]):next;
            String watch=packet(title,"",true);
            assert !watch.contains(c[3]);
            runs.action(title,"resume",id);
            assert runs.read(title).equals(first);
            String reminder=packet(title,"之前我用的什么打法来着？",false);
            assert reminder.contains("玩家在本局提过的打法")&&reminder.contains(c[2]):reminder;
            String prior=runs.backlog.page(title,id,0,12);
            assert prior.contains(c[1])&&prior.contains(c[2])&&!prior.contains("误入新局");
            runs.action(title,"delete",id);
            assert runs.selected(title).isEmpty()&&runs.backlog.recent(title,id,5).isEmpty();
            assert book.read(title).contains(c[3]);
            runs.action(title,"clear","");
            assert !new JSONArray(runs.games()).toList().contains(title);
        }
        for(String group:new String[]{"game_scope","segment_restore","story_and_moves","late_writes","long_jokes","delete_and_clear"})
            System.out.println("PASS "+group+" cases="+titles.length);
    }

    private void testMoves(){
        SceneMemory memory=new SceneMemory();
        for(String invalid:new String[]{"我用盾反打断冲锋吗？","我准备拿手刹漂移过弯","你说我用盾反打断冲锋","我用密码换跳跃技能","我想用冲刺躲开"}){
            memory.said(invalid,2000);
            assert memory.moves().length==0:invalid;
        }
        for(String v:new String[]{"我用盾反打断冲锋","我用手刹漂移过弯","我靠跳跃躲箭雨"})
            memory.said(v,3000);
        String recall=memory.sharedPrompt("我之前的打法是什么？");
        assert !recall.contains("盾反")&&recall.contains("手刹")&&recall.contains("跳跃");
        for(String q:new String[]{"刚才谁进门了","今天心情真好","我们要去哪儿"})
            assert memory.sharedPrompt(q).isEmpty();
        memory.clear();
        assert memory.moves().length==0;
        System.out.println("PASS move_negative_controls cases=5");
        System.out.println("PASS unrelated_prompts cases=3");
    }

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
    private static JSONObject before(PocketAgent a,String game,String[] line)throws Exception{
        Method method=PocketAgent.class.getDeclaredMethod("request",String.class,String.class,byte[].class,
                byte[].class,String.class,String.class,boolean.class,boolean.class,ReplyTransport.Probe.class,StringBuilder.class);
        method.setAccessible(true);
        boolean silent=line[0].isEmpty();
        byte[] body=(byte[])method.invoke(a,game,line[0],null,null,null,silent?line[2]:null,silent,false,null,new StringBuilder());
        return new JSONObject(new String(body,StandardCharsets.UTF_8));
    }
    private void longCampaigns()throws Exception{
        // Simulated elapsed time. Checkpoint, journal and retrieval paths are production code.
        String[][] games={
            {"青松岭","古井","我用盾反打断冲锋","铁扇","山门 瀑布 剑阁 石林 天堑 山道 武场 云巅"},
            {"霞光赛道","老桥","我用手刹漂移过弯","银轮","海港 环岛 隧道 坡顶 发卡弯 碎石路 河岸 决赛圈"},
            {"空岛邮差","钟楼","我靠跳跃躲箭雨","海鸥","邮局 风车 浮桥 云谷 风眼 岩壁 尖塔 回廊"}};
        PlaySessions sessions=new PlaySessions(this);
        String output=System.getProperty("session.trace");
        for(String[] g:games){
            PocketAgent a=open(g[0]);
            String id=sessions.selected(g[0]);
            try(var log=output==null?null:Files.newBufferedWriter(Path.of(output,g[0]+".jsonl"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
                for(int i=0;i<195;i++){
                    SystemClock.now+=32_000L;
                    if(i==98)a=open(g[0]);
                    String[] line=scene(g,i);
                    String previous=sessions.read(g[0]);
                    JSONObject request=before(a,g[0],line);
                    String payload=request.toString();
                    if(i>=2&&i<194&&(i-2)%4==2){
                        String needed=(i-2)%8==2?g[1]:g[2];
                        assert payload.contains(needed):g[0]+" turn "+i+" missing "+needed;
                    }
                    for(String[] other:games)if(other!=g){
                        assert !payload.contains(other[2]);
                        assert !payload.contains(other[3]);
                    }
                    if(line[0].isEmpty())a.observe(g[0],new PocketAgent.Turn("安静",line[2]),true);
                    else a.remember(g[0],line[0],line[1]);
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
            assert a.folds()>0;
            Backlog.barrier();
            List<Backlog.Entry> rows=sessions.backlog.recent(g[0],id,512);
            assert rows.size()==195:rows.size();
            for(int i=0;i<rows.size();i++)assert rows.get(i).id==i+1;
            assert rows.get(0).seen.contains(g[1]);
            assert rows.get(194).question.contains(g[3]);
        }
        for(String[] g:games){
            String title=g[0],original=sessions.read(title);
            assert !original.contains(g[4].split(" ")[0]):original;
            assert original.contains(g[1])&&original.contains(g[2])&&original.contains(g[3]):original;
            String story=packet(title,"之前的剧情里，约好了在哪儿等？",false);
            String move=packet(title,"之前的打法来着？",false);
            String nickname=packet(title,"徽章叫什么来着？",false);
            String watch=packet(title,"",true);
            assert story.contains(g[1]):story;
            assert move.contains(g[2]):move;
            assert nickname.contains(g[3]):nickname;
            assert !watch.contains(g[3])&&!watch.contains(g[2]):watch;
            for(String[] other:games)if(other!=g){
                assert !story.contains(other[1]);
                assert !move.contains(other[2]);
                assert !nickname.contains(other[3]);
            }
        }
        System.out.println("PASS synthetic_campaigns cases=3 turns=585");
    }

    private void migrationAndRetention(){
        PlaySessions runs=new PlaySessions(this);
        for(String name:new String[]{"破晓","旅店","港湾"}){
            String first=runs.current(name);
            String oldName="whale.sessions"+"title/"+PlaySessions.key(name);
            data.remove(oldName); // A legacy checkpoint with only a digest.
            assert !runs.games().contains(name);
            assert runs.current(name).equals(first)&&runs.games().contains(name);
            for(int k=0;k<5;k++)runs.action(name,"new","");
            JSONArray list=new JSONArray(runs.list(name));
            assert list.length()==5&&!list.toString().contains(first);
            runs.action(name,"clear","");
            assert !data.containsKey(oldName);
        }
        for(String name:new String[]{"密码 123456","地址 123","token 123456"}){
            runs.current(name);
            assert !runs.games().contains(name);
        }
        System.out.println("PASS legacy_titles cases=3");
        System.out.println("PASS private_titles cases=3");
    }
    private static void projection()throws Exception{
        String clock="[2026-12-27 10:30] ";
        List<DialogueContext.Round> history=List.of(new DialogueContext.Round(10,"我先捡剑","行。",""));
        for(String extra:new String[]{"上局角色说","[Notice from 掌机上屏, not a message from the owner.]\n","漏掉的上下文", ""}){
            AiriSession[] port=new AiriSession[1];
            port[0]=new AiriSession(script->{
                if(!script.contains(".begin("))return;
                JSONArray messages=new JSONArray();
                for(String s:new String[]{clock+extra+"我先捡剑","行。",clock+"继续吗"})
                    messages.put(new JSONObject().put("role",messages.length()==1?"assistant":"user").put("content",s));
                port[0].projected(1,messages.toString());
            });
            port[0].loaded=true;
            JSONArray messages=port[0].compose(history,"继续吗",false,6,()->false);
            assert (messages!=null)==extra.isEmpty();
            port[0].finish(null);
        }
        System.out.println("PASS AIRI_scope cases=4");
    }

    public static void main(String[] args)throws Exception{
        SessionMemory app=new SessionMemory();
        Observations.check();
        app.testGames();
        for(String scope:List.of("云梯","椰岛","纸舟")){
            String query="刚才一路发生什么了？只说你看到的。";
            PocketAgent actor=app.open(scope);
            actor.remember(scope,"鹿角","开心|星星糖","第一次下雨");
            actor.remember(scope,"昵称","开心|椰奶冰","湖面结冰");
            Backlog.barrier();
            String transcript=app.packet(scope,query,false);
            assert !PocketAgent.chatOnly(query);
            assert transcript.contains("第一次下雨")&&transcript.contains("湖面结冰");
            assert !transcript.contains("鹿角")&&!transcript.contains("星星糖")&&!transcript.contains("椰奶冰");
        }
        System.out.println("PASS seen_only_recap cases=3");
        app.testMoves();
        app.longCampaigns();
        app.migrationAndRetention();
        projection();
        Backlog.barrier();
    }
}
