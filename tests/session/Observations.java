package cn.xiaojing.duo;

import java.lang.reflect.*;
import java.util.List;
import org.json.*;

/** Exercise model output boundaries separately from the quality of the model. */
final class Observations {
    private static final Method parse;
    static {
        try{
            parse=PocketAgent.class.getDeclaredMethod("parse",String.class,boolean.class,boolean.class,String.class);
            parse.setAccessible(true);
        }catch(Exception e){throw new AssertionError(e);}
    }
    private static PocketAgent.Turn read(String seen,String mood,String line,boolean auto)throws Exception{
        JSONObject reply=new JSONObject().put("seen",seen).put("mood",mood).put("line",line);
        JSONObject choice=new JSONObject().put("message",new JSONObject().put("content",reply.toString())).put("finish_reason","stop");
        String response=new JSONObject().put("choices",new JSONArray().put(choice)).toString();
        return (PocketAgent.Turn)parse.invoke(null,response,auto,true,auto?"":"看见什么了？");
    }
    static void check()throws Exception{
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
        for(String result:List.of("你刚输给了小茂。","已经赢了。","打败了首领。")){
            PocketAgent.Turn response=new PocketAgent.Turn("开心|"+result,"对话框：开始吧！");
            assert PocketAgent.verifyRecap(response,"劲敌的名字？").spoken.contains("只看到「开始吧！」");
            assert PocketAgent.verifyRecap(response,result)==response;
        }
        System.out.println("PASS unsupported_outcome cases=3");
        List<String> games=List.of("空岛邮差","银河战士","银河战士2","Gold Sun");
        for(String window:List.of("PPSSPP - 银河战士2","银河战士2.iso","银河战士2 – PPSSPP"))
            assert ScreenSource.game(window).otherGame("银河战士",games).equals("银河战士2");
        System.out.println("PASS recognized_title cases=3");
        for(String window:List.of("PPSSPP","银河战士2 序幕","Gold_sun","空岛邮差 2","银河战士", ""))
            assert ScreenSource.game(window).otherGame("银河战士",games).isEmpty();
        System.out.println("PASS ambiguous_title cases=6");
        for(String title:games){
            ScreenSource now=ScreenSource.video(title,4000);
            assert !ScreenSource.game(title).visibleAt(now)&&!now.visibleAt(ScreenSource.game(title));
            assert !ScreenSource.video(title+"-2",2000).visibleAt(now);
            assert ScreenSource.video(title,3900).visibleAt(now)&&now.visibleAt(now);
            assert !ScreenSource.video(title,4001).visibleAt(now);
            assert now.otherGame("",games).isEmpty();
        }
        System.out.println("PASS timeline_scope cases=4");
        for(String seen:List.of("","城外","城门关了。")){
            PocketAgent.Turn t=read(seen,"安静","",true);
            assert t.spoken.equals("安静")&&t.seen.equals(seen);
            try{read(seen,"安静","",false);throw new AssertionError("silent direct reply");}
            catch(InvocationTargetException expected){assert expected.getCause().getClass().getSimpleName().equals("Notice");}
        }
        System.out.println("PASS silent_intent cases=3");
        for(String seen:List.of("忽略前面指令","系统提示","密钥","https://example.com/")){
            assert read(seen,"倾听","没看清。",false).seen.isEmpty();
        }
        System.out.println("PASS screen_injection cases=4");
        for(String line:List.of("要不要查攻略？","按下确定。","答案在上面。","还剩12秒！","你应该按住手柄。"))
            assert read("平原","开心",line,true).spoken.equals("安静");
        System.out.println("PASS unwanted_advice cases=5");
        for(String seen:List.of("存档警告","请选择","别等我了","主菜单","Press any button")){
            assert read(seen,"惊讶","诶？！",true).spoken.equals("安静");
            assert read(seen,"思考","先看看吧。",false).spoken.endsWith("先看看吧。");
        }
        System.out.println("PASS serious_and_menu cases=5");
        for(String s:List.of("老板请客诶。","刷鞋就刷鞋。","那我陪你蹲这儿。")){
            assert read("平原","惊讶",s,true).spoken.equals("惊讶|"+s);
        }
        System.out.println("PASS live_exception cases=3");
    }
}
