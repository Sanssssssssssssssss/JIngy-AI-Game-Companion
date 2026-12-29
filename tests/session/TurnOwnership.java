package cn.xiaojing.duo;

import java.util.List;
import java.util.concurrent.*;

/** A cancelled worker finishing setup must never open or supersede an AIRI turn. */
final class TurnOwnership extends SessionHost {
    private final PocketAgent agent;
    private final CountDownLatch setup=new CountDownLatch(1),resume=new CountDownLatch(1),done=new CountDownLatch(1);
    private boolean projected;

    private static void await(CountDownLatch gate){
        try{if(!gate.await(5,TimeUnit.SECONDS))throw new AssertionError("turn stalled");}
        catch(InterruptedException e){throw new AssertionError(e);}
    }
    @Override public Provider provider()throws java.io.IOException{
        if(setup.getCount()>0){setup.countDown();await(resume);}
        return Provider.command("offline-fixture");
    }
    TurnOwnership(SessionBridge bridge){agent=new PocketAgent(this,bridge.airi);}
    private void ask(String game,String query)throws Exception{
        var response=agent.reply(game,query,null,null,null,null,false,new ReplyTransport(false,false),()->true);
        if(query.equals("接着聊吧")){
            assert response.spoken.endsWith("听到了。");
            projected=true;
        }else assert response==PocketAgent.SKIP;
    }
    private void check(String next)throws Exception{
        FutureTask<Void> old=new FutureTask<>(()->{
            try{ask("旧游戏","走哪边呢");return null;}
            finally{done.countDown();}
        });
        new Thread(old,"delayed-turn").start();
        try{
            await(setup);
            switch(next){
                case "取消" -> agent.cancel();
                case "旧游戏" -> agent.session(next,"new","");
                default -> agent.reset();
            }
            if(!next.equals("取消"))ask(next,"接着聊吧");
        }finally{resume.countDown();}
        old.get(5,TimeUnit.SECONDS);
        assert projected!=next.equals("取消");
    }
    public static void main(String[] args)throws Exception{
        ProviderCheck.offline();
        try(var bridge=new SessionBridge(java.nio.file.Path.of(args[0]),args[1])){
            for(String next:List.of("取消","旧游戏","新游戏")){
                ProviderCheck.sent.clear();
                if(!next.equals("取消"))ProviderCheck.replies.add(ProviderCheck.answer("听到了。"));
                new TurnOwnership(bridge).check(next);
                assert ProviderCheck.sent.size()==(next.equals("取消")?0:1):next;
                if(!ProviderCheck.sent.isEmpty())assert !ProviderCheck.sent.get(0).packet().toString().contains("走哪边呢");
            }
        }
        System.out.println("PASS cancelled setup, new run and game switch");
    }
}
