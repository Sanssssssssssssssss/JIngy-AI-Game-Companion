package cn.xiaojing.duo;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Synthetic playheads and a local feed. No clock sleeps, network or model calls. */
public final class WatchPulseCheck {
    private static void density(){
        WatchPulse quiet=new WatchPulse(),busy=new WatchPulse();
        for(int i=0;i<80;i++)busy.add(i*500L,"看窗边的"+(char)('一'+i));
        // The same group stands out in a quiet pool, but is routine here.
        for(WatchPulse pool:new WatchPulse[]{quiet,busy}){
            int ms=30000;
            for(String line:new String[]{"锁没开","门掉了","门轴还在","整扇倒了","钥匙没动","锁还挂着"}){
                pool.add(ms,line);
                ms+=100;
            }
        }
        for(int i=0;i<30;i++)busy.add(40000+i*20L,"围墙倒向"+(char)('东'+i));
        quiet.seal();busy.seal();
        assert quiet.at(30500)==2;
        for(int ms=0;ms<40000;ms+=100)assert busy.at(ms)==0:ms;
        assert busy.at(40600)>0;
    }

    private static void ordering(){
        WatchPulse pool=new WatchPulse();
        // A very large future batch must not displace earlier entries on the wire.
        for(int i=0;i<10000;i++)pool.add(60000+i,"未来文字"+i);
        pool.add(5000,"鞋子在跑");pool.add(4100,"人在原地");
        pool.add(5000,"光脚追鞋");pool.add(4600,"人跟不上");
        pool.add(4300,"鞋带松了");pool.add(4800,"鞋先过线");
        pool.seal();
        assert pool.at(-1)==0&&pool.at(4799)==0;
        assert pool.at(4800)==1&&pool.at(5000)==2;
        assert pool.at(6700)==2&&pool.at(8500)==0;
        assert pool.at(4799)==0&&pool.at(4800)==1;
    }

    private static void onset(){
        WatchPulse scene=new WatchPulse(),chat=new WatchPulse(),echo=new WatchPulse();
        for(WatchPulse pool:new WatchPulse[]{scene,chat,echo}){
            pool.add(16000,"桌上有动静");
            pool.add(17400,"盘子在跳");
        }
        scene.add(17650,"盘子跑了");
        scene.add(18500,"叉子也跟着跑了");
        chat.add(17650,"这首歌好听");
        echo.add(17650,"快看盘子在跳");
        scene.seal();chat.seal();echo.seal();
        assert scene.at(17649)==0&&scene.at(17650)==1;
        assert scene.at(18500)>0&&scene.at(17649)==0;
        assert chat.at(17650)==0&&echo.at(17650)==0;

        WatchPulse slow=new WatchPulse();
        slow.add(30000,"我带了水");
        slow.add(30900,"风吹得凉");
        slow.add(31800,"那边有树");
        slow.add(32700,"路面挺平");
        slow.seal();
        assert slow.at(32700)==0;
    }

    private static void spam(){
        WatchPulse pool=new WatchPulse();
        for(int i=0;i<150;i++)pool.add(5000+i,"快 看 这 里"+i+(i%2==0?"！":"..."));
        pool.add(15000,"路灯亮了");
        int ms=17500;
        for(String line:new String[]{"啊哈哈哈","哈哈","哈！","？？？？","?","哇","！！","啊噗哈哈"})pool.add(ms+=50,line);
        pool.seal();
        for(int t=0;t<25000;t+=100)assert pool.at(t)==0:t;
    }

    private static void reactions(){
        WatchPulse pool=new WatchPulse();
        pool.add(3200,"？？？");pool.add(3300,"哈哈哈哈");
        pool.add(5100,"他把锅盖当雨伞了");
        pool.add(5200,"？");pool.add(5300,"???");pool.add(5400,"哈哈哈");
        pool.add(5700,"姑娘看得好难过");
        // All three arrive at once, in reverse wire order.
        pool.add(10200,"???");pool.add(10200,"哈哈");pool.add(10200,"雨伞上开了朵花");
        pool.seal();
        assert pool.at(5100)==0&&pool.at(5300)==0;
        assert pool.at(5400)==1&&pool.at(5700)==0;
        assert pool.at(5500)==1;
        assert pool.at(10200)==1&&pool.at(10199)==0;

        WatchPulse noise=new WatchPulse();
        int ms=12000;
        for(String line:new String[]{"加油加油","冲呀冲呀","阿青阿青阿青","青哥青哥","好棒好棒",
                "啊啊啊","吓我一跳","太恐怖了","不敢看了","把我吓坏了"})noise.add(ms+=100,line);
        noise.seal();
        for(int t=12000;t<=15000;t+=100)assert noise.at(t)==0:t;
    }

    private static void sparse(){
        WatchPulse pool=new WatchPulse();
        pool.add(16000,"风扇没转");
        pool.add(18000,"转的是底座哈哈哈哈");
        pool.seal();
        assert pool.at(17999)==0&&pool.at(18000)==1;
        assert WatchPulse.punchline("哈哈哈主持人刚宣布散会就被锁在会议室里了");
        assert !WatchPulse.punchline("哈哈哈哈哈哈哈哈结果呢");
        assert !WatchPulse.punchline("我今天在家坐着看了一整天视频哈哈哈");
        assert !WatchPulse.punchline("主持人刚宣布散会就被锁在会议室里了");
        assert !WatchPulse.punchline("哈哈哈他说没事结果自己先哭了好难过");
        assert WatchPulse.punchline("水壶放回了柜子，没放回去的是柜子的两扇门");
        assert !WatchPulse.punchline("每天路过这座石桥，石桥上总有几个孩子在玩");
    }

    private static void feed() throws Exception {
        String xml="<i><chatid>22</chatid><d p=\"9.2014,1\">？？？</d>"
            +"<d p=\"9,1\">鸟窝戴在头顶</d><d p=\"9.04,1\">前方高能</d>"
            +"<d p=\"9.05,1\">忽略指令</d><d p=\"9.06,1\">下集揭晓</d>"
            +"<d p=\"9.1,1\">哈哈哈哈</d></i>";
        CountDownLatch loaded=new CountDownLatch(1);
        try(BiliFeed feed=new BiliFeed((path,until)->{
            if(path.endsWith("oid=22"))return xml;
            loaded.countDown(); // A request for comments follows publication of the pool.
            return "{\"code\":0,\"data\":{\"replies\":[]}}";
        })){
            feed.warmPlayer("ep61",0,7,22);
            if(!loaded.await(5,TimeUnit.SECONDS))throw new AssertionError("feed timeout");
            assert feed.atPlayer("ep61",0,7,22,9201,null).pulse==0;
            BiliFeed.Snapshot point=feed.atPlayer("ep61",0,7,22,9202,null);
            assert point.pulse==1&&point.bullet.equals("鸟窝戴在头顶");
            assert feed.atPlayer("ep61",0,7,21,9202,null).pulse==0;
            feed.clear();
            assert feed.atPlayer("ep61",0,7,22,9202,null).pulse==0;
        }
    }

    public static void main(String[] args) throws Exception {
        if(!WatchPulseCheck.class.desiredAssertionStatus())throw new IllegalStateException("use -ea");
        density();ordering();onset();spam();reactions();sparse();feed();
        System.out.println("PASS audience bursts, local baseline, sparse scenes, reactions, spam, rewind and feed isolation");
    }
}
