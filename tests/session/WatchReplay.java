package cn.xiaojing.duo;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.json.*;

// Use the bundled AIRI renderer in a child process instead of implementing its protocol twice.
final class WatchReplay {
    private final AiriSession airi=new AiriSession(this::route);
    private final BufferedReader input;
    private final PrintWriter output;

    WatchReplay(Process node) {
        input=node.inputReader(StandardCharsets.UTF_8);
        output=new PrintWriter(node.outputWriter(StandardCharsets.UTF_8),true);
        airi.loaded=true;
    }

    private void route(String js){
        int start=js.indexOf('(');
        String method=js.substring(js.lastIndexOf('.',start)+1,start);
        output.println("["+JSONObject.quote(method)+","+js.substring(start+1,js.lastIndexOf(')'))+"]");
        if(method.equals("begin")){
            try {
                JSONArray a=new JSONArray(input.readLine());
                airi.projected(a.getInt(0),a.getString(1));
            } catch(Exception e) {throw new AssertionError(e);}
        }
    }

    private void sample(JSONObject item,int index,Path trace)throws Exception{
        boolean aside=item.optBoolean("aside",false);
        String question=item.getString("question");
        WatchMoment moment=new WatchMoment(item.getBoolean("series"),item.getString("name"),
            "fixture-"+index,42000,true,1,BiliFeed.clean(item.getString("bullet"),48),
            BiliFeed.clean(item.getString("comment"),48));
        airi.finish(null);
        PocketAgent agent=new PocketAgent(new ProviderCheck(),airi);
        JSONArray prev=item.getJSONArray("previous");
        if(prev.length()>0){
            var open=PocketAgent.class.getDeclaredMethod("openSession",String.class);
            open.setAccessible(true);
            open.invoke(agent,moment.title);
            assert prev.length()%2==0;
            for(int i=0;i<prev.length();i+=2)
                agent.heardWhileWatching(moment,prev.getString(i),"倾听|"+prev.getString(i+1));
        }
        ReplyTransport net=new ReplyTransport(aside,false);
        ProviderCheck.replies.clear();
        ProviderCheck.sent.clear();
        ProviderCheck.replies.add(ProviderCheck.answer("{\"mood\":\"倾听\",\"line\":\"嗯，我也看到了。\"}"));
        agent.reply(moment.title,question,null,null,null,null,aside,net,()->true,moment);
        assert net.projection.equals("AIRI"):index;
        assert ProviderCheck.sent.size()==1:index;
        JSONObject packet=ProviderCheck.sent.get(0).packet();
        JSONArray messages=packet.getJSONArray("messages");
        assert messages.length()==prev.length()+2:index;
        for(int i=0;i<prev.length();i++){
            JSONObject round=messages.getJSONObject(i+1);
            assert round.getString("role").equals(i%2==0?"user":"assistant"):index;
            assert round.getString("content").contains(prev.getString(i)):index;
        }
        String last=messages.getJSONObject(messages.length()-1).getString("content");
        assert last.contains(moment.name):index;
        if(!aside)assert last.contains(question):index;
        assert !messages.toString().contains(item.getString("expect")):index;
        for(String source:new String[]{moment.bullet,moment.comment}){
            if(!source.isEmpty()&&!question.contains(source))
                assert last.contains(source)==item.getBoolean("includeAudience"):index;
        }
        if(trace!=null)Files.writeString(trace.resolve("r"+(index+1)+".body.json"),packet.toString());
    }

    public static void main(String[] args)throws Exception{
        ProviderCheck.offline();
        Path trace=System.getProperty("session.trace")==null?null:
            Files.createDirectories(Path.of(System.getProperty("session.trace"),"watch"));
        Path root=Path.of(args[0]);
        JSONArray cases=new JSONArray(Files.readString(root.resolve("tests/watchlistener/scenes.json")));
        Process node=new ProcessBuilder(args[1],root.resolve("tests/session/airi-stdio.cjs").toString())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            WatchReplay replay=new WatchReplay(node);
            for(int i=0;i<cases.length();i++)replay.sample(cases.getJSONObject(i),i,trace);
            if(trace!=null){
                WatchVision.check(replay.airi,root,trace.resolveSibling("vision"));
                WatchRecall.check(replay.airi,trace.resolveSibling("recall"));
            }
            System.out.println("PASS "+cases.length()+" viewing requests via AIRI, roles and evidence");
        } finally {node.destroy();}
    }
}
