package cn.xiaojing.duo;

import android.os.SystemClock;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.json.*;

/** Three independent pressure runs. All stories here are synthetic. */
final class ContextWindow {
    private static JSONObject ask(PocketAgent agent,String title,String words)throws Exception{
        Method method=PocketAgent.class.getDeclaredMethod("request",String.class,String.class,byte[].class,
                byte[].class,String.class,String.class,boolean.class);
        method.setAccessible(true);
        byte[] body=(byte[])method.invoke(agent,title,words,null,null,null,null,words.isEmpty());
        return new JSONObject(new String(body,StandardCharsets.UTF_8));
    }
    private static String recap(PocketAgent a,String title,String query,int game,String kind)throws Exception{
        JSONObject packet=ask(a,title,query);
        assert packet.getString("model").equals(ReplyTransport.MODEL)&&packet.getInt("max_tokens")>=144;
        JSONArray messages=packet.getJSONArray("messages");
        // A long recap cannot evict the action contract or mix it into the user's words.
        assert messages.getJSONObject(0).getString("content").contains("cue");
        String s=messages.getJSONObject(messages.length()-1).getString("content");
        int estimate=DialogueContext.cost(s);
        assert estimate>=262144 && estimate<=DialogueContext.RECAP+2048:estimate;
        assert !s.contains("不该记住")&&!s.contains("另一个存档");
        String trace=System.getProperty("session.trace");
        if(trace!=null){
            Path dir=Files.createDirectories(Path.of(trace,"windows"));
            Files.writeString(dir.resolve(game+"-"+kind+".packet.json"),packet.toString(),StandardOpenOption.CREATE_NEW);
        }
        System.out.println("PASS context_packet game="+game+" mode="+kind+" units="+estimate+
                " bytes="+s.getBytes(StandardCharsets.UTF_8).length+" selected="+s.contains("中间可能有遗漏"));
        return s;
    }
    static void check(SessionMemory app)throws Exception{
        String[][] games={
            {"雨桥小镇","河灯","松果","橘子汽水","渔人划着竹筏把缺了一角的信封送到绿堤，钟楼的灯一直亮着。"},
            {"灰塔之夜","银匙","风铃","口袋月亮","When the guard rang the bell, the courier hid a copper key behind a broken tile."},
            {"冰原列车","蓝伞","草莓","棉花布丁","雪原を越えた最後の列車が駅に着いた。少年は赤い帽子を抱えている。"}};
        PlaySessions sessions=new PlaySessions(app);
        for(int k=0;k<games.length;k++){
            String[] g=games[k];
            String title=g[0];
            PocketAgent a=app.open(title);
            String id=sessions.selected(title);
            a.remember(title,"我们管"+g[1]+"叫"+g[2]+"，约好不许敲窗","开心|成。","青铜铃藏在"+g[1]+"里");
            a.remember(title,"我的邮箱 test@example.com","倾听|不该记住");
            int turns=12000;
            for(int i=1;i<=turns;i++){
                SystemClock.now+=100L;
                String seen="第"+i+"站。"+g[4];
                String player="第"+i+"次经过这里，我还是喜欢窗外的那盏路灯。";
                if(i==273)player=g[1]+"外号改叫"+g[3]+"，旧的作废";
                if(i==turns/2)seen="石碑刻着月见草，门后传来三声短笛。";
                if(i==turns)seen="月食结束，最后一封信抵达了。";
                a.remember(title,player,"倾听|你又数了一遍呀。",seen);
                if(i==2800)assert a.folds()==0;
                if(i%500==0)Backlog.barrier();
            }
            Backlog.barrier();
            int folds=a.folds();
            assert folds>=3:folds;
            SystemClock.now+=SceneMemory.DIALOGUE_TTL+1;
            sessions.action(title,"new","");
            app.open(title).remember(title,"新开一局","开心|另一个存档");
            sessions.action(title,"resume",id);
            a=app.open(title);
            assert a.folds()==folds;
            String callback=ask(a,title,"拿咱们改过名的那个梗，调侃一下"+g[1]).toString();
            assert callback.contains(g[2])&&callback.contains(g[3])&&callback.contains("不许敲窗");
            String middle=ask(a,title,"之前石碑上刻着什么？").toString();
            assert middle.contains("月见草")&&!middle.contains("路灯");
            String all=recap(a,title,"从头到尾帮我复盘整局游戏",k,"all");
            assert all.contains("中间可能有遗漏")&&all.contains("青铜铃")&&all.contains("月食结束");
            assert all.contains(g[2])&&all.indexOf(g[3])>all.indexOf(g[2]);
            for(String[] other:games)if(other!=g)assert !all.contains(other[3]);
            String seen=recap(a,title,"只说你看到的，梳理整局游戏",k,"seen");
            assert seen.contains("青铜铃")&&seen.contains("月食结束")&&!seen.contains("路灯")
                    &&!seen.contains(g[2])&&!seen.contains(g[3])&&!seen.contains("你又数了一遍");
            for(String q:new String[]{"","刚刚有点走神了","那个梗的外号改叫什么来着？"}){
                String daily=ask(a,title,q).toString();
                assert daily.length()<15000&&!daily.contains("另一个存档");
                if(q.isEmpty())assert !daily.contains("路灯")&&!daily.contains(g[3]);
            }
            System.out.println("PASS active_window game="+k+" turns="+turns+" folds="+folds);
        }
    }
}
