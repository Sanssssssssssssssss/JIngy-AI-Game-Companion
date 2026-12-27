package cn.xiaojing.duo;

import java.nio.file.*;
import org.json.*;

/** Replay an observation and a delayed question after the original JPEG is gone. */
final class WatchRecall {
    private static final String[][] CASES={
        {"series","门口的风铃","阿澄","我把蓝伞放在窗台了。","刚才谁把伞放在了哪儿？","阿澄、窗台"},
        {"series","临时班长","借阅单","借走：两本地理杂志","刚才借了什么，借了多少？","两本地理杂志"},
        {"series","雨后","小叶","周六在北门见。","他俩是约的哪天，哪个门？","周六、北门"},
        {"video","手作时间","第 1 步","将米纸泡软 15 秒","前面说米纸要泡几秒？","15"},
        {"video","旧桥记录","测量结果","桥长 26 米，桥宽 3 米","刚才测的桥宽多少？","3 米"},
        {"video","修理日记","第 2 步","先断电，再取下外壳。","拆壳之前那步是啥？","断电"}
    };
    // Ordinary observation, clear contrast, a payoff from an earlier frame, or a quiet scene.
    private static final String[][] MOMENTS={
        {"series","校庆","主持人","安静比赛的冠军正在放鞭炮。","", "接反差"},
        {"series","值日表","班长","点名完毕，只有我自己没来。","", "接笑点"},
        {"video","生日特辑","试吃记录","为防偷吃，蛋糕藏进了烤箱。","", "有余地"},
        {"video","自动化展","调试手记","防丢器丢了，正在人工寻找。","", "接反差"},
        {"series","值班","阿洛","快把我的椅子搬过来。","阿洛说今天绝对不坐下。", "接上前言"},
        {"series","回程","阿雪","你拿伞，我跑就行。","阿雪此前说借伞要收三颗糖。", "接上前言"},
        {"video","计时挑战","第九次尝试","拆开机器，寻找省时按钮。","开场说安装好只需一分钟。", "接上前言"},
        {"video","手工课堂","成品展示","一只装满剩料的收纳盒。","作者承诺今天绝对零剩料。", "接上前言"},
        {"series","小屋","阿澄","他的那副碗筷，我还是摆着吧。","", "留白"},
        {"series","潮汐","车站广播","去南港的车将从二号站台出发。","", "留白"},
        {"video","钟楼","施工日记","今天是修缮的第八天。","", "留白"},
        {"video","夜曲","片尾","谨以此片纪念我的老师。","", "留白"}
    };
    private static void initiative(AiriSession airi,Path folder)throws Exception{
        Files.createDirectories(folder);
        for(int i=0;i<MOMENTS.length;i++){
            String[] c=MOMENTS[i];
            WatchMoment frame=new WatchMoment(c[0].equals("series"),c[1],"watch"+i,90000,true,1,"","");
            if(!c[4].isEmpty())frame=frame.withNotes("\n00:10 "+JSONObject.quote(c[4]));
            byte[] jpeg=WatchVision.card(c[2],c[3]);
            PocketAgent agent=new PocketAgent(new ProviderCheck(),airi);
            airi.finish(null);
            ProviderCheck.sent.clear();ProviderCheck.replies.clear();
            ProviderCheck.replies.add(ProviderCheck.answer("{\"line\":\"\",\"mood\":\"安静\",\"seen\":\"窗户打开了\"}"));
            ReplyTransport net=new ReplyTransport(true,false);
            PocketAgent.Turn turn=agent.reply(frame.title,"",jpeg,null,null,null,true,net,()->true,frame);
            assert "安静".equals(turn.spoken)&&turn.seen.equals("窗户打开了");
            assert ProviderCheck.sent.size()==1&&"AIRI".equals(net.projection);
            JSONObject body=ProviderCheck.sent.get(0).packet();
            String prompt=body.getJSONArray("messages").getJSONObject(1).getJSONArray("content").getJSONObject(1).getString("text");
            assert prompt.contains(c[4])&&!prompt.contains(c[5]);
            Files.writeString(folder.resolve("t"+(i+1)+".body.json"),body.toString());
        }
    }
    static void check(AiriSession airi,Path out)throws Exception{
        // For a local model replay, supply captured model content only, never credentials.
        String recorded=System.getProperty("watch.observations");
        Files.createDirectories(out);
        for(int i=0;i<CASES.length;i++){
            String[] c=CASES[i];
            String id="n"+(i+1);
            boolean series=c[0].equals("series");
            WatchMoment first=new WatchMoment(series,c[1],id,5000,true,1,"","");
            WatchMoment later=new WatchMoment(series,c[1],id,98000,true,1,"","");
            byte[] jpeg=WatchVision.card(c[2],c[3]);
            WatchFrames cache=new WatchFrames();
            cache.ready(2200,7);cache.retain(jpeg,WatchVision.sample(jpeg),7,2200);
            airi.finish(null);
            PocketAgent agent=new PocketAgent(new ProviderCheck(),airi);
            ProviderCheck.sent.clear();ProviderCheck.replies.clear();
            String raw=recorded==null?new JSONObject().put("mood","安静").put("line","").put("seen",c[2]+" "+c[3]).toString():
                new JSONObject(Files.readString(Path.of(recorded,id+".reply.json"))).getString("content");
            ProviderCheck.replies.add(ProviderCheck.answer(raw));
            ReplyTransport ambient=new ReplyTransport(true,false);
            PocketAgent.Turn look=agent.reply(first.title,"",jpeg,null,null,null,true,ambient,()->true,first);
            assert ProviderCheck.sent.size()==1&&ambient.projection.equals("AIRI");
            JSONObject packet=ProviderCheck.sent.get(0).packet();
            assert packet.toString().contains("seen");
            Files.writeString(out.resolve(id+".body.json"),packet.toString());
            if(recorded==null)assert look.spoken.equals("安静")&&look.excerpt().contains(c[3]);
            // No delivered message, even if a returned remark was interrupted.
            airi.finish(null);
            cache.remember(first,look.excerpt(),7,2200);
            cache.ready(95200,7);
            assert cache.snapshot()==PageHistory.EMPTY;
            WatchMoment evidence=cache.context(later,7,95200);
            if(recorded==null)assert !evidence.notes.isEmpty();
            ProviderCheck.sent.clear();
            ProviderCheck.replies.add(ProviderCheck.answer("{\"mood\":\"思考\",\"line\":\"这让我想想。\"}"));
            ReplyTransport follow=new ReplyTransport(false,false);
            agent.reply(first.title,c[4],null,null,null,null,false,follow,()->true,evidence);
            assert ProviderCheck.sent.size()==1&&follow.projection.equals("AIRI");
            packet=ProviderCheck.sent.get(0).packet();
            JSONArray messages=packet.getJSONArray("messages");
            assert messages.length()==2;
            String prompt=messages.getJSONObject(1).getString("content");
            assert prompt.contains(c[4])&&!prompt.contains("image_url");
            assert evidence.notes.isEmpty()||prompt.contains(evidence.notes);
            Files.writeString(out.resolve("q"+(i+1)+".body.json"),packet.toString());
            Files.writeString(out.resolve(id+".check.json"),new JSONObject().put("question",c[4])
                .put("observation",evidence.notes).put("spoken",look.spoken).put("expect",c[5]).toString());
        }
        initiative(airi,out.resolveSibling("initiative"));
        System.out.println("PASS six delayed questions without the original JPEG or a delivered turn");
    }
}
