package cn.xiaojing.duo;

import android.content.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Exercise the actual HTTP request and response path, with all sockets disabled. */
final class ProviderCheck extends Context {
    final SessionMemory prefs=new SessionMemory();
    String credential="offline-fixture";
    public SharedPreferences getSharedPreferences(String group,int mode){return prefs.getSharedPreferences(group,mode);}
    static final List<Fake> sent=new ArrayList<>();
    static boolean revoke,limited;
    static final Queue<String> replies=new ArrayDeque<>();

    static class Fake extends HttpsURLConnection {
        final ByteArrayOutputStream data=new ByteArrayOutputStream();
        Fake(URL url){super(url);}
        public void connect(){}
        public void disconnect(){}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public OutputStream getOutputStream(){
            assert url.toString().equals("https://api.commandcode.ai/provider/v1/chat/completions");
            assert "1".equals(getRequestProperty("x-cmd-zdr"));
            assert !getInstanceFollowRedirects();
            sent.add(this);
            return data;
        }
        public int getResponseCode(){
            if(revoke)DeviceKey.version++;
            return limited&&sent.size()==2?429:200;
        }
        public String getHeaderField(String key){return "Retry-After".equals(key)?"1":null;}
        public InputStream getInputStream(){return new ByteArrayInputStream(replies.remove().getBytes(UTF_8));}
        JSONObject packet()throws Exception{return new JSONObject(data.toString(UTF_8));}
    }
    static void offline(){
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            protected URLConnection openConnection(URL u){throw new AssertionError("unexpected route");}
            protected URLConnection openConnection(URL u,Proxy p){return new Fake(u);}
        });
    }
    static String answer(String content)throws Exception{
        JSONObject choice=new JSONObject().put("finish_reason","stop").put("message",new JSONObject().put("content",content));
        return new JSONObject().put("model",ReplyTransport.MODEL).put("choices",new JSONArray().put(choice)).toString();
    }
    public static void main(String[] args)throws Exception{
        offline();
        // Malformed or conflicting gestures never swallow a valid spoken line.
        for(String cue:List.of("5","0","4","-1","8","5.5","true","null","\"5\"")){
            var host=new ProviderCheck();
            var agent=new PocketAgent(host);
            replies.add(answer("{\"mood\":\"关心\",\"line\":\"缓缓。\",\"cue\":"+cue+"}"));
            var response=agent.reply("渡口","我有点累",null,null,null,null,false,new ReplyTransport(false,false),()->true);
            assert response.spoken.equals("关心|缓缓。")&&response.performance.cue==(cue.equals("5")?5:cue.equals("8")?8:0):cue;
        }
        String speech="前面有条小路，绕个弯，居然回来了！";
        var hints=new JSONObject().put("cue",11).put("intensity",3)
            .put("beats",new JSONArray().put(new JSONObject().put("word","绕个").put("mood","倾听"))
                                        .put(new JSONObject().put("word","居然").put("mood","惊讶")));
        var act=Performance.parse(hints,speech,"讲解");
        assert act.cue==11&&act.intensity==3&&act.beats.length()==2;
        assert act.beats.getJSONObject(1).getInt("at")==speech.indexOf("居然");
        assert !act.beats.toString().contains("word");
        for(String bad:List.of("有条","回来了","我没说过","绕个","")){
            hints.getJSONArray("beats").getJSONObject(1).put("word",bad);
            assert Performance.parse(hints,speech,"讲解").beats.length()==0;
        }
        assert Performance.parse(hints.put("intensity",true),speech,"开心")==Performance.AUTO;
        String line=answer("{\"mood\":\"关心\",\"line\":\"陪你坐会儿。\"}");
        for(String mode:List.of("ok","empty","twice","wrong-model","refusal","old-key","filtered","quiet","quiet-draft","replace","resubmit","empty-busy")){
            ProviderCheck host=new ProviderCheck();
            PocketAgent agent=new PocketAgent(host);
            boolean quiet=mode.startsWith("quiet");
            revoke=mode.equals("replace");limited=mode.equals("empty-busy");
            sent.clear();replies.clear();
            switch(mode){
                case "replace","resubmit","empty-busy" -> replies.add(answer("{}"));
                case "empty" -> {replies.add(answer("{ }"));replies.add(line);}
                case "twice" -> {replies.add(answer("{}"));replies.add(answer(""));}
                case "wrong-model" -> replies.add(line.replace(ReplyTransport.MODEL,"unexpected"));
                case "old-key" -> host.credential="rc-offline-test-value";
                case "filtered" -> replies.add(answer("{}").replace("stop","content_filter"));
                case "refusal" -> replies.add(answer("{}").replace("\"content\":","\"refusal\":\"no\",\"content\":"));
                case "quiet-draft" -> replies.add(answer("{\"mood\":\"安静\",\"line\":\"要不我少说一句。\",\"seen\":\"暂停\"}"));
                case "quiet" -> replies.add(answer("{\"mood\":\"安静\",\"line\":\"\",\"seen\":\"暂停\"}"));
                default -> replies.add(line);
            }
            ReplyTransport net=new ReplyTransport(quiet,false,mode.equals("resubmit"));
            PocketAgent.Turn turn=null;
            try{
                turn=agent.reply("夜市",quiet?"":"我累了",quiet?new byte[]{-1,-40,1,2}:null,
                    null,null,null,quiet,net,()->true);
            }catch(IOException expected){
                assert !expected.getMessage().contains(host.credential);
                if(limited)assert !PocketAgent.publicMessage(expected).startsWith("CMD_429:");
            }
            assert replies.isEmpty():mode;
            assert sent.size()==(mode.equals("old-key")?0:mode.equals("empty")||mode.equals("twice")||limited?2:1):mode;
            if(sent.size()==2)assert Arrays.equals(sent.get(0).data.toByteArray(),sent.get(1).data.toByteArray());
            if(quiet)assert turn.spoken.equals("安静")&&turn.seen.equals("暂停");
            else if(mode.equals("ok")||mode.equals("empty"))assert turn.spoken.equals("关心|陪你坐会儿。");
            else assert turn==null:mode;
            for(Fake post:sent){
                JSONObject packet=post.packet();
                assert packet.getString("model").equals("deepseek/deepseek-v4.1-flash");
                assert packet.getJSONArray("messages").getJSONObject(0).getString("content").contains("JSON");
                assert !packet.toString().contains(host.credential);
            }
        }
        System.out.println("PASS provider: credentials, request, response model, empty retry, refusal and silence");
    }
}
