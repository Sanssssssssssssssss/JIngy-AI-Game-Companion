package cn.xiaojing.duo;

import java.util.ArrayDeque;

public final class SceneMemoryCheck {
    private static void checkContinuity(){
        SceneMemory memory=new SceneMemory();
        ArrayDeque<String[]> recent=new ArrayDeque<>();
        String[][] turns={
            {"我刚拿到河边那座废弃码头的钥匙。","开心","这下总算能去那边看看了。"},
            {"开门之后院子里怎么有一大片水？","思考","连台阶都淹了，水还挺深。"},
            {"你猜这池子里会不会藏着条大鱼？","吐槽","我押一包薯片，底下肯定有。"},
            {"水怎么一下子退光了，就剩个漏勺。","开心","好家伙，连水都给它漏完了。"}
        };
        for(int i=0;i<turns.length;i++){
            recent.addLast(turns[i]);
            memory.compact(recent,i*10_000L);
        }
        // A follow-up about the bet needs both the original wager and the result.
        assert memory.folds()==0 && recent.size()==4 && recent.peekFirst()==turns[0] && recent.peekLast()==turns[3];
        String saved=String.join("",memory.excerpts(false));
        assert saved.contains("钥匙") && !saved.contains("薯片");
        assert memory.nearbyTurns(139_999)==2 && memory.nearbyTurns(140_000)==1;
        assert memory.nearbyTurns(150_000)==0;
        memory.compact(recent,SceneMemory.TTL+19_999);
        assert recent.size()==4 && memory.context(SceneMemory.TTL+19_999).isEmpty();
        memory.compact(recent,SceneMemory.DIALOGUE_TTL+19_999);
        assert recent.size()==2 && memory.context(SceneMemory.DIALOGUE_TTL+19_999).isEmpty();
        memory.compact(recent,SceneMemory.DIALOGUE_TTL+20_000);
        assert recent.size()==1 && recent.peekFirst()==turns[3];
        memory.compact(recent,SceneMemory.DIALOGUE_TTL+30_000);
        assert recent.isEmpty();
    }

    private static void checkPairBudget(){
        SceneMemory memory=new SceneMemory();
        ArrayDeque<String[]> recent=new ArrayDeque<>();
        // A long conversation should survive several full windows. Every fold
        // must retain a continuous suffix with the original timestamps.
        int last=0;
        for(int i=0;i<7200;i++){
            recent.addLast(new String[]{"我在码头看见一只头顶行李箱的水鸟，第"+i+"次。","思考","行李都带了，它倒是上船呀。"});
            memory.compact(recent,i*200L);
            if(i==3599)assert memory.folds()==0 && recent.size()==3600;
            if(memory.folds()==last)continue;
            assert memory.folds()==++last && recent.size()>2500;
            int j=i+1-recent.size();
            for(String[] pair:recent)assert pair[0].endsWith("第"+(j++)+"次。");
            java.util.Iterator<Long> stamps=memory.newestTimes();
            while(stamps.hasNext())assert stamps.next()==--j*200L;
            assert j==i+1-recent.size();
        }
        assert last>=3;
        memory.compact(recent,SceneMemory.DIALOGUE_TTL+7200*200L);
        assert recent.isEmpty()&&memory.folds()==last;
    }

    private static void checkRematch(){
        SceneMemory m=new SceneMemory();
        String game="雾灯码头", catchText="玻璃瓶 × 1";
        m.see("第二回合开始",1200);
        m.see(catchText,2000);
        m.see("是否重新开始？",3500);
        m.see("主菜单，重新开始",4400);
        m.see("更改音量",5300);
        assert !m.nextAttempt(game,catchText,2100);
        m.see("正在收线",6200);
        m.see(catchText,7100);
        assert m.nextAttempt(game,catchText,2100);
        assert !m.nextAttempt(game,catchText,7200);
        assert SceneMemory.prediction("我押黑桃，输了我洗锅。");
        assert !SceneMemory.prediction("我押错了，认栽。");
        assert SceneMemory.stakes("我押黑桃，输了我洗锅。").equals("洗锅");
        assert SceneMemory.stakes("我赌一杯奶茶，下次肯定是鱼。").equals("一杯奶茶");
        assert SceneMemory.stakes("我赌他不会回来。").isEmpty();
        assert SceneMemory.prediction("这家伙要是能唱，我就当伴奏。");
        assert !SceneMemory.prediction("你说过如果赢了我就当伴奏。");
        assert !SceneMemory.prediction("要是你没心情我就不讲了。");
        assert !SceneMemory.prediction("你输了我就不笑你了。");
        assert SceneMemory.stakes("你猜错了我就笑你。").isEmpty();
        assert SceneMemory.prediction("我押黑桃，猜错了我洗锅。");
        assert SceneMemory.quietPage("悠：明天别等我了。");
        m.clear();
        assert !m.nextAttempt(game,catchText,2100);
    }

    public static void main(String[] args) {
        SceneMemory recalled=new SceneMemory();
        String extra="我猜一分十五秒，你快了整整三秒呢";
        assert extra.equals(recalled.quotedFact(extra,1));
        recalled.spoken("下一圈我猜一分十五秒。",2,true);
        assert "我猜一分十五秒。".equals(recalled.quotedFact(extra,3));
        assert extra.equals(recalled.quotedFact(extra,130000));
        assert SceneMemory.requestsQuiet("先别讲笑话啦，我想安静一会儿。");
        assert SceneMemory.requestsQuiet("小鲸，先别说话。");
        for(String q:new String[]{"这一小段别陪我聊了啊，我想光听听街上的声音。",
                "小鲸，这段你先别插嘴，让我好好听听配乐。","这里先别打岔我想听台词","先别出声了。",
                "嘘，这里好像有个铃铛声，让我听听。","小鲸，嘘——我先仔细听一下","嘘，咱先听一会儿。",
                "哎先别出声啊，我得听他往哪边扑。","等下，小鲸，先别插话，我要听清他念的是哪个字。",
                "先别打岔，我得听窗外脚步从哪边来","嘘，我想听雨。","嘘，这段很小声，我得听清楚。"})
            assert SceneMemory.requestsQuiet(q):q;
        for(String q:new String[]{"他叫我先别出声。","这一段别说话是成就名吗？","别聊了，给我查下这歌。",
                "先别说话，我想听你配音。","先别聊了，我想听听你的声音。","先别聊了，我想听你唱歌。","这段你别说话吗？",
                "嘘，这是什么声音？","他嘘了一声，让我听听。","嘘，放一段给我听听。",
                "嘘，让我听听你的声音。","嘘，先给我讲讲，我想听。","嘘，我想听你讲这个角色。",
                "小鲸，等下别说话，我想听听你配的音。","哎先别说话，我想听歌能不能帮我找一首","先别说话，帮我看看这是谁。","别出声，我想听听街上的声音，听见没？"})
            assert !SceneMemory.requestsQuiet(q):q;
        assert !SceneMemory.requestsQuiet("他刚才叫我别说话？");
        assert !SceneMemory.requestsQuiet("先别说答案，给我一点提示。");
        checkContinuity();
        checkRematch();
        assert SceneMemory.sameObservation("码头","旧雨靴 × 1","码头 钓获物 旧雨靴×1");
        assert !SceneMemory.sameObservation("码头","旧雨靴 × 1","码头 钓获物 旧雨靴×2");
        assert !SceneMemory.sameObservation("码头","右脚雨靴 × 1","左脚雨靴×1");
        assert !SceneMemory.sameObservation("码头","旧雨靴 × 1","红色旧雨靴 × 1");
        assert !SceneMemory.sameObservation("码头","任务已完成","尚未完成");
        checkPairBudget();
        assert SceneMemory.glance("").isEmpty();
        for(String line:new String[]{"彩花：要是我们赢了就好了。","没有通关","HP 11/40","HP 1/1","胜利条件：击败敌方","任务未完成","我没有获得那本书"})
            assert SceneMemory.glance(line).equals("read"):line;
        assert SceneMemory.glance("HP: 1/100").equals("tense");
        assert SceneMemory.glance("请选择要走的路").equals("choice");
        assert SceneMemory.glance("我们赢了吗？").equals("ask");
        assert SceneMemory.glance("获得：古旧的钥匙").equals("find");
        assert SceneMemory.glance("STAGE CLEAR!").equals("win");
        assert SceneMemory.glance("PHOTO FINISH!").equals("surprise");
        assert SceneMemory.glance("终点成绩 你 00:59.999 对手 01:00.001").equals("surprise");
        assert !SceneMemory.glance("终点成绩 01:21.200 01:22.000").equals("surprise");
        assert !SceneMemory.glance("比赛结果 01:10.000 01:10.003 01:10.007").equals("surprise");
        assert !SceneMemory.glance("分段时间 01:21.300 01:21.301").equals("surprise");
        assert SceneMemory.glance("结算：逆转成功").equals("surprise");
        assert SceneMemory.glance("逆转成功了吗？").equals("ask");
        assert !SceneMemory.glance("没能逆转成功").equals("surprise");
        assert SceneMemory.glance("GAME OVER").equals("lost");
        SceneMemory m=new SceneMemory();
        m.spoken("这下连灯塔都晕船了。",0,true);
        assert m.repeated("这下连灯塔都晕船啦！",62000);
        assert !m.repeated("灯塔这回招谁惹谁了？",64000);
        assert !m.repeated("没看清。",65000);
        m.spoken("等到了。",70000);
        assert !m.repeated("这下连灯塔都晕船啦！",71000);
        m.spoken("这下连灯塔都晕船了。",73000,true);
        assert !m.repeated("这下连灯塔都晕船啦！",380000);
        m.clear();
        m.said("那只青蛙我叫它老陈",0);
        assert m.context(1).contains("那只青蛙叫老陈");
        for(int i=0;i<8;i++)m.see("彩花：票"+i,10+i);
        m.see("彩花：票3",20);
        m.said("说错了，它叫小周",21);
        m.said("你觉得它叫小明吗？",22);
        m.said("我想叫它小红",23);
        m.said("这关打得我头晕了",24);
        String text=m.context(25);
        assert text.contains("那只青蛙叫小周") && !text.contains("老陈") && !text.contains("头晕");
        assert !text.contains("票1") && text.contains("票2") && text.contains("票7");
        assert text.indexOf("票3")==text.lastIndexOf("票3") && text.indexOf("票3")>text.indexOf("票7");
        assert m.context(600020).contains("小周") && !m.context(600020).contains("票");
        assert m.context(600021).isEmpty();
        m.said("这青蛙我给它取名叫老陈",620000);
        assert m.context(620001).contains("这青蛙叫老陈");
        m.said("不对，票是两张",620002);
        assert m.context(620003).contains("这青蛙叫老陈") && m.context(620003).contains("票是两张");
        m.clear();
        assert m.context(620006).isEmpty();
        ArrayDeque<String[]> recent=new ArrayDeque<>();
        String[] game={"现在是谁在说话，她弄到了什么？","岔开一下，我管那只青蛙叫老陈。","说错了，那只青蛙叫小周。",
            "我先喝口水，你可别偷看攻略啊。","换你会怎么接她这句话？","之前那两张票是去哪儿的？跟她现在问的这句有什么关系？","那只青蛙现在叫什么来着？"};
        for(int i=0;i<game.length;i++){
            recent.addLast(new String[]{game[i],"倾听","那是助手编的剧情"});
            m.compact(recent,i);
            if(i==1)assert m.context(i).contains("那只青蛙叫老陈");
            if(i>=2)assert m.context(i).contains("那只青蛙叫小周")&&!m.context(i).contains("老陈");
        }
        assert m.folds()==0 && recent.size()==game.length;
        m.said("不对，是两张。",8);
        assert m.playerNote().equals("那只青蛙叫小周") && m.correction().equals("两张");
        assert m.asksMemory("青蛙现在叫啥？") && m.asksMemory("票到底几张？");
        assert !m.context(8,false).contains("小周") && !m.context(8,false).contains("两张");
        // Asking for a prompt or abandoning a pending comment must not consume the joke.
        m.context(8);
        assert !m.nameUsed() && !m.repeated("行，小周接班！",9);
        m.spoken("行，小周接班！",9);
        assert m.nameUsed() && m.repeated("行，小周接班。",40000);
        assert !m.repeated("行，小周接班。",120009);
        assert !m.repeated("小周。",120010) && m.nameUsed();
        String[] examples={"我还差一把银钥匙","我已经找到密码123456","我刚找到小船了吗？","我打算如果能回去就存档",
                "我刚没看到后门","我刚拿到你看这里","我刚找到邮箱 abc@example.com","我刚拿到蓝宝石"};
        for(String example:examples){
            recent.addLast(new String[]{example,"开心","很长很长的一句助手台词，绝对不能当作玩家经历。"});
            m.compact(recent,120020);
        }
        for(int i=0;i<240;i++){
            recent.addLast(new String[]{"我看看第"+i+"页","倾听","咱俩慢慢看。"});
            m.compact(recent,120021+i);
        }
        String[] latest={"我看看","思考",new String(new char[270]).replace('\0','鱼')};
        recent.addLast(latest);
        m.compact(recent,300000);
        assert recent.peekLast()==latest && m.folds()==0;
        String summary=m.context(300001);
        assert summary.contains("小周") && summary.contains("银钥匙") && summary.contains("蓝宝石");
        assert summary.contains("两张") && m.nameUsed();
        assert !summary.matches("(?s).*(助手|老陈|偷看|密码|邮箱|小船|回去|后门|你看).*");
        assert m.context(720020).isEmpty();
        recent.clear();
        m.clear();
        assert m.folds()==0 && m.context(800000).isEmpty() && !m.nameUsed();
        m.restore(new String[]{},new String[]{},"那只青蛙叫两张","",true,810000);
        assert m.playerNote().isEmpty() && !m.nameUsed();
        System.out.println("Scene memory checks passed");
    }
}
