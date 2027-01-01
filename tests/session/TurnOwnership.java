package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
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
    // A stalled read may ignore disconnect and interruption until the socket times out.
    private static final class Page extends ProviderCheck.Fake {
        final CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1),closed=new CountDownLatch(1);
        final String text;
        Page(String text)throws Exception{super(new URL("https://mcp.exa.ai/mcp"));this.text=text;}
        public OutputStream getOutputStream(){return data;}
        public int getResponseCode(){
            started.countDown();
            for(;;)try{
                if(release.await(10,TimeUnit.SECONDS))return 200;
                throw new AssertionError("stalled article");
            }catch(InterruptedException ignored){}
        }
        public InputStream getInputStream(){
            String body="{\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"https://example.org/ "+text+"\"}]}}";
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
        public void disconnect(){closed.countDown();}
    }
    private static final BlockingQueue<Page> pages=new LinkedBlockingQueue<>();
    private static String readPage()throws Exception{
        var reply=new org.json.JSONObject(AgentRoundTrip.call("read","url","https://example.org/old-page"));
        var fn=reply.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            .getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function");
        fn.put("arguments",new org.json.JSONObject(fn.getString("arguments")).put("source","EXA").toString());
        return reply.toString();
    }
    private static void tools(SessionBridge bridge)throws Exception{
        var voice=Executors.newFixedThreadPool(2); // Same capacity as Companion.
        var a=new PocketAgent(new ProviderCheck(),bridge.airi);
        var first=new Page("过期线索甲");
        var second=new Page("过期线索乙");
        var fresh=new Page("蓝灯在船尾");
        pages.addAll(List.of(first,second,fresh));
        ProviderCheck.sent.clear();
        try{
            Callable<PocketAgent.Turn> tool=()->a.reply("渡口","灯在哪",null,null,null,null,false,
                new ReplyTransport(false,false),()->true);
            ProviderCheck.replies.add(AgentRoundTrip.call("search","query","旧船"));
            var old=voice.submit(tool);
            await(first.started);
            a.cancel();
            ProviderCheck.replies.add(readPage());
            var next=voice.submit(tool);
            await(second.started);
            assert second.data.toString(StandardCharsets.UTF_8).contains("web_fetch_exa");
            assert a.session("渡口","new","");
            ProviderCheck.replies.add(AgentRoundTrip.call("search","query","新渡口"));
            ProviderCheck.replies.add(ProviderCheck.answer("蓝灯在船尾。"));
            var current=voice.submit(tool);
            await(fresh.started);
            // Neither the microphone nor the next tool may depend on those sockets returning.
            assert old.get(1,TimeUnit.SECONDS)==PocketAgent.SKIP;
            assert next.get(1,TimeUnit.SECONDS)==PocketAgent.SKIP;
            await(first.closed);await(second.closed);
            // At capacity, report non-dispatch so AIRI can still answer with what it knows.
            String busy=new WebResearch().runTool(()->{throw new AssertionError("queued a stale lookup");});
            assert busy.contains("未发出");
            first.release.countDown();second.release.countDown();
            assert fresh.closed.getCount()==1;
            fresh.release.countDown();
            assert current.get(5,TimeUnit.SECONDS).spoken.endsWith("蓝灯在船尾。");
            assert ProviderCheck.sent.size()==4;
            String last=ProviderCheck.sent.get(3).packet().toString();
            assert last.contains("蓝灯在船尾")&&!last.contains("过期线索")&&!last.contains("旧船")&&!last.contains("old-page");
        }finally{
            first.release.countDown();second.release.countDown();fresh.release.countDown();
            a.cancel();voice.shutdownNow();
        }
    }
    public static void main(String[] args)throws Exception{
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            protected URLConnection openConnection(URL u){
                assert u.toString().equals("https://mcp.exa.ai/mcp");
                return pages.remove();
            }
            protected URLConnection openConnection(URL u,Proxy p){assert p==Proxy.NO_PROXY;return new ProviderCheck.Fake(u);}
        });
        try(var bridge=new SessionBridge(java.nio.file.Path.of(args[0]),args[1])){
            for(String next:List.of("取消","旧游戏","新游戏")){
                ProviderCheck.sent.clear();
                if(!next.equals("取消"))ProviderCheck.replies.add(ProviderCheck.answer("听到了。"));
                new TurnOwnership(bridge).check(next);
                assert ProviderCheck.sent.size()==(next.equals("取消")?0:1):next;
                if(!ProviderCheck.sent.isEmpty())assert !ProviderCheck.sent.get(0).packet().toString().contains("走哪边呢");
            }
            tools(bridge);
        }
        System.out.println("PASS cancelled setup, new run, game switch and overlapping tool cancellation");
    }
}
