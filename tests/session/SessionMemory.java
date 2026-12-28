package cn.xiaojing.duo;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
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

    PocketAgent open(String game) throws Exception {
        PocketAgent agent=new PocketAgent(this);
        Method method=PocketAgent.class.getDeclaredMethod("openSession",String.class);
        method.setAccessible(true);
        method.invoke(agent,game);
        return agent;
    }
    private String packet(String game,String query,boolean ambient)throws Exception{
        return packet(game,query,ambient,null);
    }
    private String packet(String game,String query,boolean ambient,byte[] frame)throws Exception{
        return packet(open(game),game,query,ambient,frame);
    }
    private String packet(PocketAgent agent,String game,String query,boolean ambient,byte[] frame)throws Exception{
        Method method=PocketAgent.class.getDeclaredMethod("dialogue",String.class,String.class,byte[].class,
                byte[].class,String.class,String.class,boolean.class,ReplyTransport.Probe.class,StringBuilder.class);
        method.setAccessible(true);
        JSONArray body=(JSONArray)method.invoke(agent,game,query,frame,null,null,null,ambient,null,new StringBuilder());
        return body.toString();
    }
    private void followThrough()throws Exception{
        String game="云端擂台";
        PocketAgent a=open(game);
        a.remember(game,"头顶星星的是我，月亮才是对手。","倾听|好，我在星星这儿。");
        a.remember(game,"谁赢就让谁选晚饭。","开心|你赢了就吃面。");
        a.remember(game,"那要是打平呢？","思考|两个人各吃半碗。");
        a.remember(game,"等等，还在算最后一分。","倾听|筷子先放下。");
        Backlog.barrier();
        byte[] frame={-1,-40,3,4};
        for(String q:List.of("出来了！","行了，轮到哪边？","这下呢？")){
            String current=packet(a,game,q,false,frame);
            assert current.contains("头顶星星")&&current.contains("谁赢就让谁选晚饭")&&current.contains("各吃半碗"):q;
        }
        assert !packet(a,game,"",true,frame).contains("头顶星星");
        for(String q:List.of("依你的意思，最后是谁亏了？","照你刚才的猜法，谁先起身啊？","按你的逻辑，到底是哪一方？")){
            String current=packet(a,game,q,false,null);
            assert current.contains("各吃半碗")&&current.contains("筷子先放下"):q;
        }
        for(String proposal:List.of("我过关了你就送我个绰号。","你猜中我就替你敲鼓。","如果出现彩虹，我们就去划船。")){
            String title="小码头"+proposal.substring(0,3);
            PocketAgent crew=open(title);
            crew.remember(title,proposal,"开心|成交！");
            for(int i=0;i<5;i++)crew.remember(title,"开第"+i+"只箱子吧。","倾听|好。");
            Backlog.barrier();
            String recap=packet(crew,title,"咱们说好的呢？",false,null);
            assert recap.contains(proposal):proposal;
        }
        for(String q:List.of("他说我输了你就替他跑一圈。","我赢了就直接到下一关了。","这把我赢了就行。"))
            assert !DialogueContext.proposal(q):q;
        // A turn in the conversation is not always an instruction to play
        // our part yet. Retain the original trigger and relevant changes.
        PocketAgent partner=open("城门长跑");
        partner.remember("城门长跑","说好我跑完全程你就喊我追风大王。","开心|等你到终点。");
        partner.remember("城门长跑","改叫闪电侠吧。","吐槽|先跑完再说。");
        partner.remember("城门长跑","给封面换成绿底了。","倾听|挺亮。");
        partner.remember("城门长跑","还剩一圈。","倾听|我看着呢。");
        JSONArray turns=new JSONArray(packet(partner,"城门长跑","过线了！",false,frame));
        String ready=turns.getJSONObject(turns.length()-1).toString();
        assert ready.contains("跑完全程")&&ready.contains("改叫闪电侠")&&!ready.contains("换成绿底"):ready;
        for(String q:List.of("我才学会漂移，一转弯就飞走了","你给我鼓个掌嘛","海报写着我赢了你就喊万岁。","片尾那句「等灯亮了再唱」听着好酸。")){
            assert !DialogueContext.proposal(q)&&!DialogueContext.withheld(q):q;
        }
        assert DialogueContext.withheld("暗号是：小鹿归队，等我进城再喊。");
        assert !DialogueContext.nameRecall("谁踩线谁才改名，先别喊出来。");
        System.out.println("PASS setup, sides and speaker reasoning across ordinary short follow-ups");
    }
    private void emphasizedSubjects()throws Exception{
        String title="山间赛道", player="你没碰铃，是我拉响的。", whale="我负责举旗，是你负责计时。";
        PocketAgent agent=open(title);
        agent.remember(title,player,"倾听|"+whale);
        Backlog.barrier();
        JSONArray request=new JSONArray(packet(title,"咱们接着聊。",false));
        String user=request.getJSONObject(1).getString("content"),reply=request.getJSONObject(2).getString("content");
        assert user.contains(player)&&user.contains("小鲸没碰铃")&&user.contains("朋友拉响的"):user;
        assert reply.contains(whale)&&reply.contains("小鲸负责举旗")&&reply.contains("朋友负责计时"):reply;
        assert !packet(title,"",true).contains("负责举旗");
    }
    private void boundaries()throws Exception{
        String title="山谷茶座";
        PocketAgent agent=open(title);
        agent.remember(title,"我一进洞就迷路了。","倾听|路牌都长得一样。");
        Backlog.barrier();
        String quiet=packet(title,"陪我坐会儿吧。",false);
        assert quiet.contains("轻声")&&quiet.contains("路牌")&&!quiet.contains("旧约"):quiet;
        agent.remember(title,"如果天黑了，我就替你点灯。","开心|灯油给你备好啦。");
        Backlog.barrier();
        quiet=packet(title,"突然有点累，陪我坐会儿吧。",false);
        assert quiet.contains("轻声")&&!quiet.contains("旧约"):quiet;

        String gate="集市南门";
        agent=open(gate);
        agent.remember(gate,"卫兵对商人说，如果我回来晚了，你就锁门。","思考|卫兵还没回来。");
        Backlog.barrier();
        String story=packet(gate,"天黑了，该上锁了吗？",false);
        assert story.contains("卫兵对商人说")&&!story.contains("小鲸就锁门")&&!story.contains("旧约"):story;
        agent.remember(gate,"我哥明天要做手术，这事先别提。","关心|我在。");
        agent.remember(gate,"守门人说「小猫先走」。","开心|我猜后面是河马。");
        Backlog.barrier();
        String quote=packet(gate,"按刚才守门人说的话，谁先走？",false);
        assert quote.contains("小猫先走")&&!quote.contains("手术")&&!quote.contains("河马"):quote;
        agent.remember(gate,"我哥明天要做手术，这事先别提。","关心|好。");
        Backlog.barrier();
        quote=packet(gate,"按刚才守门人说的话，谁先走？",false);
        assert quote.contains("小猫先走")&&!quote.contains("手术")&&!quote.contains("河马"):quote;
        agent.remember(gate,"守门人说「小猫先走」。","开心|我猜后面是河马。","菜单：开始新旅程");
        agent.remember(gate,"我哥说「明天做手术」，这事先别提。","关心|我在。");
        Backlog.barrier();
        quote=packet(gate,"按刚才守门人说的话，谁先走？",false);
        assert quote.contains("小猫先走")&&!quote.contains("手术")&&!quote.contains("河马")&&!quote.contains("新旅程"):quote;
        PocketAgent walk=open("雨天的桥");
        walk.remember("雨天的桥","走到桥头我就掉下去了。","倾听|桥断了一半。");
        Backlog.barrier();
        String next=packet("雨天的桥","给这幅画配个标题吧。",false);
        assert next.contains("桥头")&&!next.contains("旧约"):next;
        System.out.println("PASS comfort, third parties and reported speech isolation");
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

    private void checkResume()throws Exception{
        for(String title:List.of("冰谷驿站","游乐场","河口公园")){
            PocketAgent a=open(title);
            for(int i=1;i<=18;i++)a.remember(title,"走到第"+i+"间屋了","开心|我看到第"+i+"面旗了。");
            Backlog.barrier();
            String text=packet(title,"咱俩接着聊",false);
            assert text.contains("第7间屋")&&text.contains("第18面旗"):text;
            PlaySessions store=new PlaySessions(this);
            String tail=new JSONObject(store.read(title)).getJSONArray("turns").toString();
            assert tail.contains("第7间屋")&&tail.contains("第18面旗")&&!tail.contains("第6间屋"):tail;
            PocketAgent resumed=open(title);
            Method call=PocketAgent.class.getDeclaredMethod("dialogue",String.class,String.class,byte[].class,
                byte[].class,String.class,String.class,boolean.class,ReplyTransport.Probe.class,StringBuilder.class);
            call.setAccessible(true);
            String screen=call.invoke(resumed,title,"这块牌子是什么颜色的？",null,null,null,"金色的牌子",false,null,null).toString();
            assert !screen.contains("第7间屋"):screen;
            String recall=packet(title,"还记得我们第7间屋时聊过什么吗？",false);
            assert recall.contains("第7面旗"):recall;
            resumed.remember(title,"账号是不能读出来的","关心|先收起来。");
            resumed.remember(title,"换到下一局了","开心|冲呀。");
            Backlog.barrier();
            String fresh=new JSONObject(store.read(title)).getJSONArray("turns").toString();
            assert fresh.contains("冲呀")&&!fresh.contains("账号")&&!fresh.contains("第18面旗"):fresh;
        }
        System.out.println("PASS restart_dialogue_window cases=3");
        System.out.println("PASS current_screen_without_old_chat cases=3");
        System.out.println("PASS private_tail_barrier cases=3");
        int match=0;
        for(String score:List.of("SCORE 1240","3,750 Pts","642 分")){
            String title="雨夜球场"+(++match);
            PocketAgent a=open(title);
            // More time labels than the retrieval window, before the first real score.
            for(int i=1;i<=7;i++){
                a.observe(title,new PocketAgent.Turn("安静","还剩 "+i+" 分钟"),true);
                a.observe(title,new PocketAgent.Turn("安静","晚上 "+i+" 点钟"),true);
            }
            a.remember(title,"我猜有八千分","开心|我猜有九千分。",score);
            for(int i=1;i<=7;i++)a.observe(title,new PocketAgent.Turn("安静","第"+(i+1)+"局  总分 "+(800+i)),true);
            for(String q:List.of("咱们第一局打了多少分还记得吗？","第一局打了多少分？")){
                String recall=packet(title,q,false);
                assert recall.contains("上屏「"+score+"」")&&!recall.contains("八千分")&&!recall.contains("九千分"):recall;
                assert !recall.contains("还剩 1 分钟")&&!recall.contains("晚上 1 点钟"):recall;
            }
        }
        System.out.println("PASS first_score_without_clocks_or_guesses cases=3");
    }

    private void escapedCheckpoint()throws Exception{
        PlaySessions sessions=new PlaySessions(this);
        for(String mark:List.of("\"","\\","\\\"")){
            String title="纸条"+mark;
            PocketAgent a=open(title);
            String[] questions=new String[12],answers=new String[12];
            for(int i=0;i<questions.length;i++){
                questions[i]=("纸条"+i+mark.repeat(96)).substring(0,96);
                answers[i]=("回信"+i+mark.repeat(64)).substring(0,64);
                a.remember(title,questions[i],"开心|"+answers[i]);
            }
            // Every pair fits the individual limits. Escaping the whole window
            // must drop the oldest pairs instead of leaving an earlier save.
            JSONArray tail=new JSONObject(sessions.read(title)).getJSONArray("turns");
            assert tail.length()>0&&tail.length()<questions.length:tail.length();
            for(int i=0;i<tail.length();i++){
                int original=questions.length-tail.length()+i;
                JSONArray pair=tail.getJSONArray(i);
                assert questions[original].equals(pair.getString(1))&&answers[original].equals(pair.getString(3));
            }
            JSONArray body=new JSONArray(packet(title,"咱俩接着聊",false));
            String user=body.getJSONObject(body.length()-3).getString("content");
            assert user.startsWith("玩家说：\"[")&&user.endsWith(JSONObject.quote(questions[11]).substring(1));
            assert body.getJSONObject(body.length()-2).getString("content").equals("小鲸说："+JSONObject.quote(answers[11]));
        }
        System.out.println("PASS escaped_checkpoint_tail cases=3");
    }

    private void delayedJournal()throws Exception{
        Field field=Backlog.class.getDeclaredField("IO");
        field.setAccessible(true);
        ExecutorService io=(ExecutorService)field.get(null);
        PlaySessions sessions=new PlaySessions(this);
        for(String query:List.of("咱俩接着聊","还记得我说过什么吗？","")){
            String title="夜班车"+query;
            PocketAgent a=open(title);
            String id=sessions.selected(title);
            sessions.append(title,id,null,"开心","末班车来啦。","铃声响起");
            CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
            Future<Boolean> gate=io.submit(()->{
                entered.countDown();
                return release.await(5,TimeUnit.SECONDS);
            });
            try{
                assert entered.await(2,TimeUnit.SECONDS);
                a.remember(title,"我的账号是红雀","倾听|小秘密收好。");
                a.remember(title,"我捡了颗紫水晶","开心|亮得像葡萄。");
                long start=System.nanoTime();
                String body=before(a,title,new String[]{query,"","站台"}).toString();
                assert System.nanoTime()-start<TimeUnit.SECONDS.toNanos(2);
                assert !gate.isDone()&&!body.contains("末班车来啦"):body;
                assert !body.contains("红雀")&&!body.contains("小秘密收好"):body;
                assert body.contains("紫水晶")==!query.isEmpty()&&body.contains("亮得像葡萄")==!query.isEmpty():body;
            }finally{release.countDown();}
            assert gate.get();
            List<Backlog.Entry> rows=sessions.backlog.recent(title,id,10);
            assert rows.size()==2&&rows.get(1).question.contains("紫水晶");
            assert before(a,title,new String[]{"咱俩接着聊","",""}).toString().contains("末班车来啦");
        }
        System.out.println("PASS delayed_journal_and_private_turn cases=3");
    }

    private void screenAndDialogueAge()throws Exception{
        PlaySessions sessions=new PlaySessions(this);
        for(int minutes:new int[]{9,29,30}){
            String title="气象台"+minutes;
            PocketAgent a=open(title);
            a.observe(title,new PocketAgent.Turn("安静","窗外有只白鹭"),true);
            a.remember(title,"我很喜欢雨天","开心|屋檐在敲鼓。");
            SystemClock.now+=minutes*60_000L;
            a.remember(title,"我又回来了","倾听|刚好赶上。");
            JSONObject saved=new JSONObject(sessions.read(title));
            assert saved.getJSONArray("screen").toString().contains("白鹭")==(minutes<10):saved;
            JSONArray turns=saved.getJSONArray("turns");
            assert turns.length()==(minutes<30?2:1)&&turns.toString().contains("刚好赶上"):saved;
            assert turns.toString().contains("屋檐在敲鼓")==(minutes<30):saved;
            assert packet(title,"复盘整局游戏",false).contains("屋檐在敲鼓");
        }
        System.out.println("PASS separate_screen_dialogue_expiry cases=3");
    }

    private void startupPages()throws Exception{
        String title="灯塔值班",page="木船靠在灯塔旁";
        String warning="Do not use a different Memory Stick during gameplay or autosaving will be disabled.";
        String clipped="Do not use a different Memory Sti…r autosaving will be disabled.";
        PlaySessions runs=new PlaySessions(this);
        PocketAgent a=open(title);
        String intro="THIS GAME LOADS AND SAVES DATA AUTOMATICALLY AT CERTAIN POINTS AND OVERWRITES THE LAST USED SAVE SLOT DURING AUTO SAVE. X CONTINUE";
        for(String text:List.of(page,"本作故事纯属虚构，如有雷同纯属巧合。","このゲームはオートセーブに対応しています。",intro,warning,warning))
            a.observe(title,new PocketAgent.Turn("安静",text),true);
        Backlog.barrier();
        List<Backlog.Entry> journal=runs.backlog.recent(title,runs.selected(title),12);
        assert journal.size()==5&&journal.get(4).seen.equals(warning);
        JSONArray screen=new JSONObject(runs.read(title)).getJSONArray("screen");
        assert screen.length()==1&&screen.getString(0).equals(page):screen;
        String query="刚才一路发生什么了？只说你看到的。";
        String story=lastPrompt(title,query);
        assert story.contains(page)&&!story.contains("虚构")&&!story.contains("オートセーブ")&&!story.contains("Memory Stick"):story;
        String translation=lastPrompt(title,"刚才那句英文警告是什么意思？");
        assert translation.contains(warning):translation;

        String key="whale.sessions"+PlaySessions.key(title);
        JSONArray old=new JSONArray(data.get(key));
        JSONObject stored=old.getJSONObject(0).getJSONObject("summary");
        stored.getJSONArray("screen").put(clipped).put(intro.substring(0,33)+"…"+intro.substring(intro.length()-30));
        stored.put("clues",new JSONArray().put("本作品人物均为虚构"));
        data.put(key,old.toString());
        JSONObject run=new JSONArray(runs.list(title)).getJSONObject(0);
        assert run.getString("label").equals(page)&&run.getJSONObject("memory").getJSONArray("上屏").getString(0).equals(page):run;
        assert !runs.read(title).contains("autosaving")&&!runs.read(title).contains("虚构")&&!runs.read(title).contains("CONTINUE");
        assert data.get(key).equals(old.toString());

        for(String text:List.of("本游戏会自动保存，请按下○继续","这里有个存档点，别忘了存档。","阿澄：本作纯属虚构？那我算什么？",
                "This game uses autosave. Not enough memory.","长时间游戏可能引起不适，请及时休息。")){
            a.observe(title,new PocketAgent.Turn("安静",text),true);
            assert runs.read(title).contains(text):text;
        }
        System.out.println("PASS startup_pages_journal_recap_and_legacy_preview");
    }

    private void declarationOnly()throws Exception{
        for(String name:List.of("树洞","山门","走廊")){
            PocketAgent a=open(name);
            a.recordDeclaration(name,"我们管这条路叫观光隧道");
            a.recordDeclaration(name,"这条路改叫秘密通道");
            a.recordDeclaration(name,"这条路叫什么来着？");
            a.recordDeclaration(name,"这条路改叫微信账号");
            a.recordDeclaration("隔壁","这条路改叫早班车");
            Backlog.barrier();
            PlaySessions store=new PlaySessions(this);
            List<Backlog.Entry> saved=store.backlog.recent(name,store.selected(name),10);
            assert saved.size()==2:saved.size();
            for(Backlog.Entry e:saved)assert e.answer.isEmpty()&&e.seen.isEmpty();
            assert a.folds()==0;
            assert packet(name,"之前我给这条路改成什么名字了？",false).contains("秘密通道");
            assert !packet(name,"",true).contains("秘密通道");
            a.remember(name,"这条路改叫秘密通道","开心|嘘，咱俩知道就好。");
            Backlog.barrier();
            String full=packet(name,"复盘整局游戏",false);
            assert full.split("这条路改叫秘密通道",-1).length==2 && full.contains("咱俩知道就好"):full;
            assert store.backlog.recent(name,store.selected(name),10).size()==3;
        }
        System.out.println("PASS submitted_declaration_without_answer cases=3");
    }

    private String lastPrompt(String game,String question)throws Exception{
        JSONArray messages=new JSONArray(packet(game,question,false));
        return messages.getJSONObject(messages.length()-1).getString("content");
    }
    private void promises()throws Exception{
        for(boolean player:List.of(true,false)){
            String title="钟楼约定"+player;
            String bet="我押紫队，输了我就弹琴。",other="我押橙队。";
            open(title).remember(title,player?bet:other,"开心|"+(player?other:bet));
            Backlog.barrier();
            String latest=lastPrompt(title,"我们各押哪一队，谁输了要弹琴？");
            assert latest.contains(player?"玩家自己承诺":"小鲸自己承诺"):latest;
            assert !latest.contains(player?"小鲸自己承诺":"玩家自己承诺");
        }
        assert DialogueContext.undertaking("店长说‘输了我就弹琴。’",true).isEmpty();
        assert DialogueContext.undertaking("如果输了我就弹琴吗？",false).isEmpty();
        for(String[] row:List.of(
                new String[]{"黄昏镇","要是河马过河呢？","要是它过河，我就给它吹口哨。","还记得我们的约定吗？"},
                new String[]{"林海","如果狐狸进门呢","如果它进门，我就给它开茶会。","记不记得咱俩的约定"},
                new String[]{"飞行塔","假如小鸟倒飞怎么办？","要是它会倒飞，我就唱首歌。","还记得我们说好什么吗"})){
            PocketAgent a=open(row[0]);
            a.remember(row[0],row[1],"开心|"+row[2]);
            assert PocketAgent.chatOnly(row[3]):row[3];
            String now=lastPrompt(row[0],row[3]);
            assert now.contains(row[1])&&now.contains("小鲸「"+row[2]+"」"):now;
            for(int i=0;i<40;i++)a.remember(row[0],"走了"+i+"步","倾听|到路口了。");
            Backlog.barrier();
            String later=lastPrompt(row[0],row[3]);
            assert later.contains(row[1])&&later.contains("小鲸「"+row[2]+"」"):later;
            assert !lastPrompt(row[0],"角色刚才说过的约定是什么？").contains(row[2]);
        }
        System.out.println("PASS recalled_condition_and_speaker cases=3");
        for(String[] row:List.of(
                new String[]{"码头","要是船靠岸，我就给船长敬礼。","有位嘉宾该上场了吧？","敬礼"},
                new String[]{"雪山","我答应你，全员平安就学海豹叫。","该听见什么动静啦？","海豹"},
                new String[]{"餐厅","如果拿到金牌，我就烤两块饼干。","轮到你了吧？","饼干"})){
            String title=row[0];
            PocketAgent a=open(title);
            a.remember(title,"来点彩头吧","开心|"+row[1]);
            for(int n=0;n<14;n++)a.remember(title,"接着走"+n,"倾听|嗯。");
            a.remember(title,"读读上一句","倾听|店主：我答应你明天回来。");
            a.remember(title,"你猜呢？","思考|我猜我们说好了我就学狐狸叫。","我答应给玩家十个金币");
            Backlog.barrier();
            String near=lastPrompt(title,row[2]);
            assert near.contains("小鲸「"+row[1]+"」")&&!near.contains("狐狸叫")&&!near.contains("十个金币"):near;
            assert !lastPrompt(title,"上次开场发生了什么？").contains(row[3]);
            assert !lastPrompt(title,"我应该买什么装备了？").contains(row[3]);
            assert !packet(title,"",true).contains(row[3]);
            a.remember(title,"赌约的条件改成拿到银牌。","开心|行。");
            for(int n=0;n<100;n++)a.remember(title,"看下一页"+n,"倾听|好。");
            Backlog.barrier();
            String far=lastPrompt(title,"还欠我"+row[3]+"吧？");
            assert far.contains(row[1])&&far.indexOf("银牌")>far.indexOf(row[1]):far;
            a.remember(title,"刚才那个赌约作废。","开心|行。");
            a.remember(title,"走吧。","思考|赌约改成我给你跳舞。");
            Backlog.barrier();
            String voided=lastPrompt(title,"有人要兑现诺言啦。");
            assert voided.contains("朋友后来更正「刚才那个赌约作废。」")&&!voided.contains("跳舞"):voided;
            new PlaySessions(this).action(title,"new","");
            assert !lastPrompt(title,"有人要兑现诺言啦。").contains(row[1]);
        }
        String game="热气球";
        PocketAgent a=open(game);
        a.remember(game,"如果飞过塔尖，我就鼓掌三下。","开心|我等着。");
        a.remember(game,"你呢？","开心|如果气球落水，我就讲个笑话。");
        Backlog.barrier();
        String own=lastPrompt(game,"该你兑现鼓掌的承诺了吧？");
        assert own.contains("朋友「如果飞过塔尖，我就鼓掌三下。」")&&!own.contains("讲个笑话"):own;
        String unknown=lastPrompt(game,"小鲸，该你了吧？");
        assert !unknown.contains("鼓掌三下")&&!unknown.contains("讲个笑话"):unknown;
        assert DialogueContext.perspective("我守前门，你拿钥匙。",true).contains("小鲸拿钥匙");
        for(String line:List.of("我姐在笑，你来评评。","我俩不信，你来解释。","你的杯子丢了，我陪你找。"))
            assert DialogueContext.perspective(line,true).isEmpty():line;
        String run="旧车站";
        PocketAgent partner=open(run);
        partner.remember(run,"说好了，绕完三圈你就封我为弯道车神。","开心|一圈都不能少哦。");
        partner.remember(run,"改叫秋名山的风吧。","开心|行，我记下了。");
        partner.remember(run,"路边那只猫改叫麻团。","倾听|像刚炸好的。");
        Backlog.barrier();
        String restored=lastPrompt(run,"这趟我手都开酸了，该你兑现了吧？");
        assert restored.contains("绕完三圈")&&restored.contains("后来更正「改叫秋名山的风")
                &&!restored.contains("后来更正「路边那只猫"):restored;
        assert !lastPrompt("另一个存档","该你兑现了吧？").contains("秋名山的风");
        for(String q:List.of("这关应该怎么过？","上面这行写的什么？","哎，有点烦，不想玩了。")){
            String request=packet(partner,run,q,false,new byte[]{1,2});
            assert !new JSONArray(request).getJSONObject(0).getString("content").contains("现行约定"):q;
        }
        System.out.println("PASS implicit_promises_and_scope cases=3");
        System.out.println("PASS corrected_and_cancelled_promises cases=3");
        System.out.println("PASS speaker_and_ambiguous_promises cases=2");
    }

    private void sharedMemory()throws Exception{
        // Outlive both the resume checkpoint and the 96-row casual chat search.
        for(String[] row:List.of(
                new String[]{"云梯镇","如果我跑到六百米，你就请我吃饭。","之前的约定取消。","这顿算谁的？"},
                new String[]{"风车谷","打到九十分，我就买你一杯奶茶。","不是九十分，改成八十分。","有人该兑现了吧？"},
                new String[]{"海螺湾","如果我过三关，我就给你做早餐。","赌约的条件改成拿到银牌。","谁欠谁？"})){
            String title=row[0],revision=row[2];
            PocketAgent a=open(title);
            a.remember(title,row[1],"开心|成交。");
            a.remember(title,revision,"倾听|好。");
            boolean extra=revision.contains("银牌");
            if(extra)a.remember(title,"彩头换成讲个笑话。","开心|行。");
            for(int i=0;i<100;i++)a.remember(title,"走到第"+i+"盏路灯。","倾听|嗯。");
            Backlog.barrier();
            String prompt=lastPrompt(title,row[3]);
            assert prompt.contains(row[1])&&prompt.indexOf(revision)>prompt.indexOf(row[1]):prompt;
            assert !prompt.contains("朋友定过的彩头"):prompt;
            if(extra)assert prompt.indexOf("讲个笑话")>prompt.indexOf(revision):prompt;
            new PlaySessions(this).action(title,"new","");
            String fresh=lastPrompt(title,row[3]);
            assert !fresh.contains(revision)&&!fresh.contains(row[1]):fresh;
        }
        for(String[] row:List.of(
                new String[]{"帆船","船长对副手说，咱俩就叫灯塔队。","船长说，赌约作废。"},
                new String[]{"茶馆","老板说：「我想好了，咱俩就叫灯塔队。」","掌柜说，如果我输了我就弹琴。"},
                new String[]{"水寨","「咱俩就叫灯塔队。」","旁白：赌约条件改成找到宝箱。"})){
            String title=row[0];
            PocketAgent a=open(title);
            a.remember(title,"小鲸，咱俩就叫青鱼队。","开心|我喜欢。");
            a.remember(title,"如果我赢了，我就买你一份年糕。","开心|成交。");
            a.remember(title,row[1],"倾听|嗯。");
            a.remember(title,row[2],"倾听|哦。");
            for(int i=0;i<20;i++)a.remember(title,"走了"+i+"步。","倾听|好。");
            Backlog.barrier();
            String team=lastPrompt(title,"咱俩队名是什么？"),pact=lastPrompt(title,"有人该兑现了吧？");
            assert team.contains("青鱼队")&&!team.contains("灯塔队"):team;
            assert pact.contains("年糕")&&!pact.contains(row[2]):pact;
        }
        String title="星光球场";
        PocketAgent a=open(title);
        a.remember(title,"如果我跑到三百米，你就请我吃馄饨。","倾听|这我可没答应。");
        a.remember(title,"如果我拿到八十分，我就请你喝酸奶。","开心|好呀。");
        for(int i=0;i<20;i++)a.remember(title,"看台第"+i+"排。","倾听|嗯。");
        Backlog.barrier();
        String refused=lastPrompt(title,"那碗馄饨该谁请？");
        assert refused.contains("没答应")&&!refused.contains("酸奶"):refused;
        String unclear=lastPrompt(title,"谁请客？");
        assert !unclear.contains("馄饨")&&!unclear.contains("酸奶"):unclear;
        System.out.println("PASS durable_revisions_and_reported_speech cases=8");
    }

    private void longCallbacks()throws Exception{
        for(String[] test:List.of(
                new String[]{"荒漠电台","灯塔","晾衣杆","追风筝","不得唱歌","午时落下黑雨"},
                new String[]{"稻田旧事","石桥","湿袜子","海底桥","不准跺脚","渔夫到桥头卖伞"},
                new String[]{"云游车站","列车","胖毛虫","慢半拍","不许迟到","列车绕山逆行"})){
            String name=test[0],object=test[1];
            PocketAgent agent=open(name);
            agent.remember(name,"我们管"+object+"叫"+test[2]+"，"+test[4],"开心|行，咱俩定的。",object+"上挂着灯笼");
            for(int i=0;i<240;i++){
                agent.remember(name,"这次转场好快啊，第"+i+"页","倾听|刚看清就没了。","路过第"+i+"站");
                if(i==21)agent.remember(name,"外号改叫"+test[3]+"，旧的作废","开心|说好了。");
                if(i==32){
                    PocketAgent.Turn lost=new PocketAgent.Turn("吐槽|这是一句过期旁白",test[5]);
                    agent.observe(name,lost,true);
                    agent.missedRemark(name,lost);
                    agent.missedRemark("隔壁那局",new PocketAgent.Turn("开心|错局","远处的火山爆发"));
                }
            }
            Backlog.barrier();
            assert agent.folds()==0;
            String recall=packet(name,"拿咱们改过名的那个梗，调侃一下"+object,false);
            assert recall.contains(test[2])&&recall.contains(test[3])&&recall.contains(test[4]):recall;
            JSONArray turns=new JSONArray(recall);
            String prompt=turns.getJSONObject(turns.length()-1).getString("content");
            assert prompt.contains(test[2])&&prompt.lastIndexOf(test[2])<prompt.lastIndexOf(test[3])&&!prompt.contains("咱俩定的"):prompt;
            assert prompt.lastIndexOf("上挂着灯笼")<prompt.lastIndexOf(test[2]):prompt;
            String story=packet(name,"刚才一路发生什么了？只说你看到的。",false);
            assert story.contains(test[5])&&!story.contains(test[2])&&!story.contains(test[3]);
            String full=packet(name,"复盘整局游戏",false);
            assert full.contains(test[5])&&!full.contains("过期旁白")&&!full.contains("火山爆发");
            assert !packet(name,"",true).contains(test[3]);
        }
        for(String[] test:List.of(
                new String[]{"河畔来信","信鸽","灰羽毛","信箱里飘出一封邀请信","信鸽送来了钥匙"},
                new String[]{"小小城主","卫兵","塔楼","卫兵在塔楼敲钟","卫兵选上了国王"},
                new String[]{"山路旅人","向导","木桥","向导说木桥坏了","向导送了我把伞"})){
            PocketAgent agent=open(test[0]);
            agent.remember(test[0],"这个要不要管？","吐槽|"+test[4],test[3]);
            agent.remember(test[0],"我说不定是外星人呢","思考|咦。","路口有一把伞");
            Backlog.barrier();
            String query="最开始"+test[1]+"那段发生了什么？";
            String reply=packet(test[0],query,false);
            assert reply.contains(test[3])&&!reply.contains(test[4])&&!reply.contains("外星人"):reply;
            assert !DialogueContext.pastEvent("最开始你给"+test[1]+"起了什么外号？");
            assert !DialogueContext.pastEvent("之前"+test[2]+"和现在有什么不同？");
        }
        for(String q:List.of("轮到你啦，那段配音准备好没？","舞台交给你，来一段刚才说的，好吗？")){
            List<DialogueContext.Round> live=new ArrayList<>();
            live.add(new DialogueContext.Round(123,"再下雨你就报幕","那我来演乌云。",""));
            DialogueContext.select(null,"无档","",q,live,false,false,false,null,0,()->false);
            assert live.size()==1:q;
        }
        for(String q:new String[]{"刚才发生了什么？","刚刚谁在说话？","你还记得开头发生了什么？","刚才谁说舞台给你，请上场？"}){
            List<DialogueContext.Round> live=new ArrayList<>();
            live.add(new DialogueContext.Round(123,"胡乱猜","邻居登基",""));
            DialogueContext.select(null,"无档","",q,live,false,false,false,null,0,()->false);
            assert live.isEmpty():q;
            String title="山谷来信"+q.length()+q;
            PocketAgent a=open(title);
            a.remember(title,"我猜是邻居登基","倾听|也许呢。","国王：立刻停赛");
            Backlog.barrier();
            String body=packet(title,q,false);
            assert body.contains("国王：立刻停赛")&&!body.contains("邻居登基"):body;
        }
        for(String q:new String[]{"这个装备怎么换成弓？","这个按键怎么改成跳跃？","这个发型换成哪个？"}){
            assert !DialogueContext.archiveOnly(q)&&!PocketAgent.chatOnly(q):q;
        }
        for(String[] t:List.of(new String[]{"寒星","小火炉","夏日茶"},new String[]{"小河","大海","天池"},new String[]{"独木舟","水上巴士","慢车"})){
            String name="庆典"+t[0];
            PocketAgent agent=open(name);
            for(String line:new String[]{"开局咱们的暗号就叫"+t[0],"这条小船就叫"+t[2],"暗号我想了想改成"+t[1]+"，之前那个不要了","小船改叫飞行器，旧的作废"}){
                assert !PocketAgent.chatOnly(line)&&!DialogueContext.lookup(line):line;
                agent.remember(name,line,"开心|行呀。");
            }
            for(int i=0;i<50;i++)agent.remember(name,"赶路呢，第"+i+"站","倾听|路好远。");
            agent.remember(name,"拿咱们新版暗号调侃一下这事儿","开心|哈哈。");
            Backlog.barrier();
            String reply=packet(name,"用咱们"+t[0]+"那个梗接一下",false);
            assert reply.contains(t[0])&&reply.contains(t[1])&&!reply.contains("飞行器"):reply;
        }
        System.out.println("PASS independent_renames cases=3");
        System.out.println("PASS plot_without_lexical_overlap cases=3");
        System.out.println("PASS live_settings_not_callbacks cases=3");
        System.out.println("PASS plot_versus_speculation cases=3");
        System.out.println("PASS plot_versus_current cases=3");
        System.out.println("PASS revised_joke_after_restart cases=3");
        System.out.println("PASS missed_page_without_reply cases=3");
        System.out.println("PASS missed_page_scope cases=3");
    }
    private void bilingualScenes()throws Exception{
        for(String[] g:List.of(
                new String[]{"雾夜","黄车","蛋黄包","Passengers must wait until morning.","乘客下车时还可以做什么？"},
                new String[]{"空港","油罐","大可乐","The tank arrives on Friday.","油罐哪天送到？"},
                new String[]{"林场","飞船","薄荷糖","The only landing site is on the hill.","飞船能在哪儿着陆？"})){
            String title=g[0];
            PocketAgent a=open(title);
            a.remember(title,"咱们管"+g[1]+"叫"+g[2],"开心|那它能飞到月亮去。",g[3]);
            for(int i=0;i<33;i++)a.remember(title,"走到第"+i+"站了","倾听|走吧。","Round "+i);
            Backlog.barrier();
            String shared=packet(title,"我说咱们那趟车上，"+g[4],false);
            assert shared.contains(g[2])&&shared.contains(g[3])&&!shared.contains("月亮"):shared;
            String story=packet(title,"后来那位司机提醒过，"+g[4],false);
            assert story.contains(g[3])&&!story.contains(g[2])&&!story.contains("月亮"):story;
            assert !DialogueContext.archiveOnly("所以刚才那场我算赢了吗？");
            assert !DialogueContext.pastEvent("刚才我们聊过什么？");
        }
        System.out.println("PASS bilingual_gameplay cases=3");
    }

    private void evidenceBoundaries()throws Exception{
        String title="北岸";
        PocketAgent a=open(title);
        a.remember(title,"我小时候在山里追过松鼠","惊讶|你追的怕是野猪。","将军名叫夜莺");
        for(int i=1;i<111;i++)a.remember(title,"继续走 "+i,"倾听|看看。","HP "+i+"/270");
        a.remember(title,"真会跑","惊讶|我猜桥能飞。","刚离开码头的船又折返了");
        Backlog.barrier();
        for(String when:List.of("一开始","开场","上一章")){
            String s=packet(title,when+"那位将军叫什么？",false);
            assert s.contains("夜莺")&&!s.contains("野猪"):s;
        }
        String story=packet(title,"刚才那艘船是第一次来吗？",false);
        assert story.contains("又折返")&&!story.contains("桥能飞")&&!story.contains("夜莺"):story;
        String own=packet(title,"我说我小时候在山里追过什么来着？",false);
        assert own.contains("追过松鼠")&&!own.contains("野猪")&&!own.contains("夜莺"):own;
        String hud=packet(title,"左上角还有多少血？",false,new byte[]{1,2});
        assert hud.contains("image_url")&&!hud.contains("/270"):hud;
        for(String q:List.of("第一次升级，给我鼓个掌不过分吧","第一次开火，有点紧张","第一次通关！"))
            assert !DialogueContext.archiveOnly(q)&&!PocketAgent.chatOnly(q):q;
        String persona=new JSONArray(packet(title,"今天开心吗？",false)).getJSONObject(0).getString("content");
        for(String q:List.of("打完这关陪我聊会儿吗？","这家伙你喜欢吗？","这车我管它叫夜班车，谁迟到谁唱歌")){
            String prompt=new JSONArray(packet(title,q,false)).getJSONObject(0).getString("content");
            assert persona.equals(prompt):q;
        }
        System.out.println("PASS conversation evidence boundaries");
    }

    private void testMoves(){
        SceneMemory memory=new SceneMemory();
        for(String invalid:new String[]{"我用盾反打断冲锋吗？","我准备拿手刹漂移过弯","你说我用盾反打断冲锋","我用密码换跳跃技能","我想用冲刺躲开"}){
            memory.said(invalid,2000);
            assert memory.moves().length==0:invalid;
        }
        for(String v:new String[]{"我用盾反打断冲锋","我用手刹漂移过弯","我靠跳跃躲箭雨"})
            memory.said(v,3000);
        String recall=memory.sharedPrompt("我之前的打法是什么？",true);
        assert !recall.contains("盾反")&&recall.contains("手刹")&&recall.contains("跳跃");
        for(String q:new String[]{"刚才谁进门了","今天心情真好","我们要去哪儿"})
            assert memory.sharedPrompt(q,true).isEmpty();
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
                byte[].class,String.class,String.class,boolean.class,ReplyTransport.Probe.class,StringBuilder.class);
        method.setAccessible(true);
        boolean silent=line[0].isEmpty();
        byte[] body=(byte[])method.invoke(a,game,line[0],null,null,null,silent?line[2]:null,silent,null,new StringBuilder());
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
            // Sparse play should not incur capacity folds.
            assert a.folds()==0;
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
        PocketAgent agent=new PocketAgent(this);
        for(String name:new String[]{"破晓","旅店","港湾"}){
            String first=runs.current(name);
            String oldName="whale.sessions"+"title/"+PlaySessions.key(name);
            data.remove(oldName); // A legacy checkpoint with only a digest.
            assert !runs.games().contains(name);
            assert agent.matchGame(ScreenSource.game(name),"").isEmpty();
            assert runs.current(name).equals(first)&&runs.games().contains(name);
            assert agent.matchGame(ScreenSource.game(name),"").equals(name);
            for(int k=0;k<4;k++)assert runs.action(name,"new","");
            String snapshot=runs.list(name);
            assert !runs.action(name,"new","")&&!runs.action(name,"new","stale");
            assert snapshot.equals(runs.list(name));
            assert runs.action(name,"new",first);
            assert !runs.action(name,"new",first);
            JSONArray list=new JSONArray(runs.list(name));
            assert list.length()==5&&!list.toString().contains(first);
            runs.action(name,"clear","");
            assert !data.containsKey(oldName);
        }
        for(String name:new String[]{"密码 123456","地址 123","token 123456"}){
            assert !agent.allowGame(name)&&runs.current(name).isEmpty();
            assert !runs.action(name,"new","")&&!data.containsKey("whale.sessions"+PlaySessions.key(name));
        }
        assert !agent.allowGame(null)&&!agent.allowGame(" ")&&!agent.allowGame("长".repeat(97));
        String hidden="山路赛车 ULUS123456";
        data.put("whale.sessions"+PlaySessions.key(hidden),"[{\"id\":\"legacy\",\"active\":true,\"time\":1}]");
        assert agent.allowGame(hidden)&&!agent.allowGame(hidden+"7");
        assert runs.current(hidden).equals("legacy")&&!runs.library().contains(hidden);
        assert runs.action(hidden,"clear","")&&!agent.allowGame(hidden);
        // Reopen an older title by name after both viewing groups and a
        // complete row of more recent games have fallen off the shortcuts.
        String title="潮汐钟楼",episode="一起追番",id=runs.current(title),group=runs.current(episode);
        runs.append(title,id,"馆长在几楼？","讲解","顶楼。","");
        runs.save(title,id,new JSONObject().put("goal","到顶楼找馆长").toString());
        for(int i=0;i<19;i++)runs.current("秋日山谷"+i);
        PlaySessions reopened=new PlaySessions(this);
        JSONArray recent=new JSONArray(reopened.games());
        assert recent.length()==16&&!recent.toString().contains(title);
        assert reopened.library().contains(title)&&reopened.library().contains(episode);
        ScreenSource old=ScreenSource.game("PPSSPP - "+title+".iso");
        assert agent.allowGame(title)&&agent.matchGame(old,"秋日山谷18").equals(title);
        assert agent.matchGame(old,"").equals(title);
        assert !reopened.library().contains("密码 123456");
        assert reopened.current(title).equals(id)&&reopened.current(episode).equals(group);
        assert reopened.read(title).contains("顶楼");
        assert reopened.backlog.recent(title,id,1).get(0).answer.equals("顶楼。");
        reopened.action(title,"clear","");
        assert agent.matchGame(old,"").isEmpty();
        assert !reopened.library().contains(title)&&reopened.current(episode).equals(group);
        System.out.println("PASS older games, viewing group and journal survive the recent list");
        System.out.println("PASS legacy_titles cases=3");
        System.out.println("PASS private_titles cases=3");
    }
    private void objectNames()throws Exception{
        String title="洗衣铺",next="咱俩接着聊。";
        PocketAgent agent=open(title);
        PlaySessions sessions=new PlaySessions(this);
        String run=sessions.selected(title);
        String line="先别喊……那我叫它“蹦蹦袜”？掉盆里再改。";
        agent.remember(title,"水盆是蓝的。","倾听|看到了。");
        agent.remember(title,"这袜子又蹦起来了。","开心|"+line);
        Backlog.barrier();
        for(String prompt:List.of(packet(agent,title,next,false,null),packet(title,next,false))){
            JSONArray turns=new JSONArray(prompt);
            assert turns.length()==6&&turns.getJSONObject(1).getString("content").contains("水盆是蓝的");
            assert turns.getJSONObject(4).getString("content").contains(JSONObject.quote(line));
        }
        assert sessions.backlog.recent(title,run,1).get(0).answer.equals(line);
        for(String[] pair:List.of(
                new String[]{line,"知道啦。"},
                new String[]{"说吧。","我叫小林。"+line},
                new String[]{"还有呢？",line+"我住海边。"},
                new String[]{"就这？",line+"联 系 方 式在这。"},
                new String[]{"我叫小李。",line},
                new String[]{"换一个？","我叫它“我叫阿星”。"},
                new String[]{"再来。","我叫它“密码”。"},
                new String[]{"咋办？","那我叫它蓝莓。"}))
            agent.remember(title,pair[0],"开心|"+pair[1]);
        agent.remember(title,"新的话题。","倾听|接着说。");
        Backlog.barrier();
        assert sessions.backlog.recent(title,run,16).size()==3;
        JSONArray saved=new JSONObject(sessions.read(title)).getJSONArray("turns");
        assert saved.length()==1&&saved.getJSONArray(0).getString(1).equals("新的话题。");
        String live=packet(agent,title,next,false,null);
        assert live.contains("新的话题")&&!live.contains("蹦蹦袜")&&!live.contains("小林");
        String restored=packet(title,next,false);
        assert restored.contains("新的话题")&&!restored.contains("小林")&&!restored.contains("海边");
        System.out.println("PASS quoted object names survive live context, restart and journal with private boundaries");
    }
    private void nameOrigins()throws Exception{
        // Different nouns in the question and the original line. The answer is
        // in the exchange, not an earlier frame or a generic game-level note.
        String title="晴天港";
        PocketAgent agent=open(title);
        String player="我管开渡船的老爷爷叫薄荷糖。",echo="薄荷糖，倒是挺甜。";
        agent.remember(title,player,"开心|"+echo);
        Backlog.barrier();
        for(String q:List.of("刚刚咱给船夫起的什么名？","你记得我给船夫取了啥名字吗？","薄荷糖这个外号是谁起的？",
                "刚才那个名字是你取的吗？","那小名不是我先想出来的吗？","薄荷糖这称呼是不是你提的",
                "谁先给船夫起的外号？","给他起名的人是谁？","他的名儿是我还是你起的？")){
            assert PocketAgent.chatOnly(q)&&!DialogueContext.pastEvent(q):q;
            JSONArray body=new JSONArray(packet(title,q,false));
            assert body.length()==4:body;
            assert body.getJSONObject(1).getString("role").equals("user")&&body.getJSONObject(1).getString("content").contains(player);
            assert body.getJSONObject(2).getString("role").equals("assistant")&&body.getJSONObject(2).getString("content").contains(echo);
            assert !body.toString().contains("上屏「」");
        }
        agent.remember(title,"给纸船取个名字吧。","吐槽|纸船就叫栗子壳吧。");
        agent.remember(title,"栗子壳，好啊。","开心|那就这么定啦。");
        for(int i=0;i<32;i++)agent.remember(title,"到第"+i+"站了。","倾听|接着走。");
        Backlog.barrier();
        String answer=packet(title,"之前你给纸船取的什么名字？",false);
        assert answer.contains("小鲸「纸船就叫栗子壳吧。")&&!answer.contains("只认朋友的原话"):answer;
        assert !packet(title,"",true).contains("栗子壳");
        // Neither a previous guess nor a cached nickname is game evidence.
        String plot="刚才船夫说他叫什么？";
        String absent=packet(title,plot,false);
        assert absent.contains("没有能核对的旧记录")&&!absent.contains("凭刚看到的原文")&&!absent.contains("薄荷糖"):absent;
        agent.remember(title,"我猜他姓宋。","思考|或许姓陈。","船夫：我叫白叔。");
        Backlog.barrier();
        String seen=packet(title,plot,false);
        assert seen.contains("船夫：我叫白叔")&&!seen.contains("薄荷糖")&&!seen.contains("姓宋")&&!seen.contains("姓陈"):seen;
        assert !PocketAgent.chatOnly("看看上屏，船夫在游戏里叫什么名字？");
        assert !DialogueContext.nameRecall("你给我取个什么名好呢？");
        assert !DialogueContext.nameRecall("游戏里是谁给船夫起的名字？");
        assert !DialogueContext.nameRecall("我给纸船起的名字是晨星。");
        String q="还记得你给纸船取的什么名字吗？";
        PlaySessions sessions=new PlaySessions(this);
        String run=sessions.selected(title);
        sessions.action(title,"new","");
        for(String other:List.of(title,"晴天港外传")){
            String fresh=packet(other,q,false);
            assert !fresh.contains("栗子壳")&&fresh.contains("没有能核对的旧记录"):fresh;
        }
        sessions.action(title,"resume",run);
        assert packet(title,q,false).contains("栗子壳");
        System.out.println("PASS name origins, missing evidence, screen truth and save isolation");
    }
    private static void projection()throws Exception{
        long at=java.time.LocalDateTime.of(2026,12,27,10,30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        String clock="[2026-12-27 10:30] ";
        List<DialogueContext.Round> history=List.of(new DialogueContext.Round(at,"我先捡剑","行。",""));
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
            JSONArray messages=port[0].compose("local",history,"继续吗",false,6,at,()->false);
            assert (messages!=null)==extra.isEmpty();
            port[0].finish(null);
        }
        System.out.println("PASS AIRI_scope cases=4");
        for(int count:new int[]{24,8,2}){
            boolean ambient=count==2,screen=count!=24;
            String notice="[Notice from 掌机上屏, not a message from the owner.]\n";
            String quiet="\n[Speak about this notice only if it fits now, or stay quiet.]";
            List<DialogueContext.Round> rounds=new ArrayList<>();
            for(int i=0;i<50;i++)rounds.add(new DialogueContext.Round(at,ambient?"":"问"+i,"答"+i,"景"+i));
            DialogueContext.bound(rounds,screen,ambient);
            assert rounds.size()==count&&rounds.get(0).answer.equals("答"+(50-count));
            JSONArray rows=new JSONArray();
            for(int i=50-count;i<50;i++){
                rows.put(new JSONObject().put("role","user").put("content",clock+(ambient?notice+"景"+i:"问"+i)));
                rows.put(new JSONObject().put("role","assistant").put("content","答"+i));
            }
            rows.put(new JSONObject().put("role","user").put("content",clock+(ambient?notice+"现在"+quiet:"现在")));
            AiriSession[] port=new AiriSession[1];
            int[] id={0};
            port[0]=new AiriSession(script->{if(script.contains(".begin("))port[0].projected(++id[0],rows.toString());});
            port[0].loaded=true;
            assert port[0].compose("local",rounds,"现在",ambient,count+1,at,()->false)!=null;
            port[0].finish("收到。");
            // A stale timestamp or an omitted complete pair invalidates the projection.
            assert port[0].compose("local",rounds,"现在",ambient,count+1,at+60_000,()->false)==null;
            rows.remove(0);rows.remove(0);
            assert port[0].compose("local",rounds,"现在",ambient,count+1,at,()->false)==null;
            assert port[0].fallbackReason().equals("格式拒收");
            rounds.clear();
            for(int i=0;i<50;i++)rounds.add(new DialogueContext.Round(at,ambient?"":"问".repeat(90),"答".repeat(90),"景".repeat(90)));
            DialogueContext.bound(rounds,screen,ambient);
            assert rounds.size()==(ambient?1:screen?5:12):rounds.size();
        }
        System.out.println("PASS AIRI_window full, stale, omitted and budget x 3 modes");
    }

    private void dialoguePages()throws Exception{
        String title="水巷旅人";
        PocketAgent agent=open(title);
        PlaySessions runs=new PlaySessions(this);
        String run=runs.selected(title);
        for(int i=1;i<=65;i++){
            runs.append(title,run,"","倾听","","未说出的画面");
            runs.append(title,run,"第"+i+"问","讲解","回答"+i,"识别证据");
        }
        agent.remember(title,null,"吐槽|邮差又走反了。","背后的门牌");
        String line="撑伞出发，".repeat(30)+"桥头见。";
        agent.reading(title,"念这句",line,"小满");
        for(int i=0;i<130;i++)runs.append(title,run,"","倾听","","纯观察");
        runs.append(title,run,"没等到回答","倾听","","");
        Backlog.barrier();
        String raw=agent.dialoguePage(title,run,0,50,null,()->false);
        JSONObject first=new JSONObject(raw);
        JSONArray rows=first.getJSONArray("rows");
        assert rows.length()==50&&first.getBoolean("more");
        assert !raw.contains("纯观察")&&!raw.contains("未说出")&&!raw.contains("识别证据")&&!raw.contains("背后的门牌");
        for(int i=0;i<48;i++)assert rows.getJSONObject(i).getString("question").equals("第"+(18+i)+"问");
        assert rows.getJSONObject(48).getString("answer").equals("邮差又走反了。");
        JSONObject reading=rows.getJSONObject(49);
        assert reading.getBoolean("reading")&&reading.getString("question").equals("念这句");
        assert reading.getString("answer").equals("小满："+line);
        long quote=reading.getLong("id");
        assert runs.backlog.fetch(title,run,quote+1,1,null).get(0).seen.equals(reading.getString("answer"));
        runs.append(title,run,"新一句","开心","刚到的新句","");
        long before=first.getLong("before");
        assert before==rows.getJSONObject(0).getLong("id");
        JSONObject older=new JSONObject(agent.dialoguePage(title,run,before,50,null,()->false));
        assert !older.getBoolean("more")&&older.getLong("before")==0&&older.getJSONArray("rows").length()==17;
        for(int i=0;i<17;i++)assert older.getJSONArray("rows").getJSONObject(i).getString("answer").equals("回答"+(i+1));
        assert agent.dialoguePage(title,run,0,50,null,()->true).equals(Backlog.EMPTY_PAGE);
        runs.action(title,"new","");
        assert agent.dialoguePage(title,run,0,50,null,()->false).equals(Backlog.EMPTY_PAGE);
        for(boolean series:new boolean[]{true,false}){
            String group=series?WatchMoment.SERIES:WatchMoment.VIDEO;
            PocketAgent watch=open(group);
            String id=runs.selected(group);
            WatchMoment current=new WatchMoment(series,"北站","同片/cid41",5998,true,7,"","");
            WatchMoment later=new WatchMoment(series,"北站","同片/cid41",5999,true,7,"","");
            WatchMoment other=new WatchMoment(series,"北站","同片/cid42",5000,true,8,"","");
            WatchMoment unknown=new WatchMoment(series,"北站","同片/cid41",-1,false,8,"","");
            watch.heardWhileWatching(current,"几点发车？","讲解|快了。");
            watch.heardWhileWatching(current,null,"吐槽|钟又慢了。");
            watch.heardWhileWatching(other,"别的分段","开心|红帽子");
            watch.heardWhileWatching(later,"下一刻","开心|蓝围巾");
            watch.heardWhileWatching(unknown,"不知进度","开心|金眼镜");
            Backlog.barrier();
            String page=watch.dialoguePage(group,id,0,50,current,()->false);
            assert new JSONObject(page).getJSONArray("rows").length()==2&&page.contains("快了")&&page.contains("钟又慢了");
            assert !page.contains("帽子")&&!page.contains("围巾")&&!page.contains("眼镜")&&!page.contains(current.key);
            assert watch.dialoguePage(group,id,0,50,later,()->false).contains("蓝围巾");
            assert watch.dialoguePage(group,id,0,50,null,()->false).equals(Backlog.EMPTY_PAGE);
            String hidden=watch.dialoguePage(group,id,0,50,unknown,()->false);
            assert hidden.contains("金眼镜")&&!hidden.contains("快了")&&!hidden.contains("蓝围巾");
        }
        System.out.println("PASS 50 delivered dialogue rounds, earlier messages, quotations, runs, readings, parts and rewinds");
    }

    public static void main(String[] args)throws Exception{
        SessionMemory app=new SessionMemory();
        new SessionMemory().dialoguePages();
        new SessionMemory().followThrough();
        new SessionMemory().emphasizedSubjects();
        new SessionMemory().boundaries();
        Observations.check();
        new SessionMemory().objectNames();
        new SessionMemory().nameOrigins();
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
        app.checkResume();
        app.escapedCheckpoint();
        app.delayedJournal();
        app.screenAndDialogueAge();
        new SessionMemory().startupPages();
        app.declarationOnly();
        app.promises();
        app.sharedMemory();
        app.longCallbacks();
        app.bilingualScenes();
        app.evidenceBoundaries();
        app.testMoves();
        app.longCampaigns();
        app.migrationAndRetention();
        ArchiveCapacity.check();
        ContextWindow.check(app);
        projection();
        Backlog.barrier();
    }
}
