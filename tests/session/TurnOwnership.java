package cn.xiaojing.duo;

import android.content.Context;
import android.content.SharedPreferences;
import java.net.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;

/** A cancelled worker finishing setup must never open or supersede an AIRI turn. */
final class TurnOwnership extends Context implements PocketAgent.Projection {
    private final SessionMemory prefs=new SessionMemory();
    private final PocketAgent agent=new PocketAgent(this,this);
    private final CountDownLatch setup=new CountDownLatch(1),resume=new CountDownLatch(1),done=new CountDownLatch(1);
    private boolean projected;

    @Override public SharedPreferences getSharedPreferences(String name,int mode){
        return prefs.getSharedPreferences(name,mode);
    }
    private static void await(CountDownLatch gate){
        try{if(!gate.await(5,TimeUnit.SECONDS))throw new AssertionError("turn stalled");}
        catch(InterruptedException e){throw new AssertionError(e);}
    }
    String key(){
        if(setup.getCount()>0){setup.countDown();await(resume);}
        return "offline-fixture";
    }
    @Override public JSONArray compose(List<DialogueContext.Round> pairs,String input,boolean aside,int limit,BooleanSupplier stopped){
        assert input.equals("接着聊吧"):"cancelled request reached AIRI: "+input;
        projected=true;
        resume.countDown();
        await(done);
        assert !stopped.getAsBoolean():"newer turn was interrupted";
        agent.cancel(); // End the test before HTTP.
        return null;
    }
    @Override public void finish(String line){}

    private void ask(String game,String query)throws Exception{
        agent.reply(game,query,null,null,null,null,false,new ReplyTransport(false,false),()->true);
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
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            protected URLConnection openConnection(URL url){throw new AssertionError("offline");}
            protected URLConnection openConnection(URL url,Proxy proxy){throw new AssertionError("offline");}
        });
        for(String next:List.of("取消","旧游戏","新游戏"))new TurnOwnership().check(next);
        System.out.println("PASS cancelled_setup_before_projection cases=3");
    }
}
