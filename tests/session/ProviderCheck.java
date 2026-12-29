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
    Provider alternate;
    Provider provider()throws IOException{return alternate==null?Provider.command(credential):alternate;}
    public SharedPreferences getSharedPreferences(String group,int mode){return prefs.getSharedPreferences(group,mode);}
    static final List<Fake> sent=new ArrayList<>();
    static boolean revoke,limited;
    static final Queue<String> replies=new ArrayDeque<>();
    static final Queue<Integer> codes=new ArrayDeque<>();
    static String retryAfter="1";
    static Runnable discarded=()->{};

    static class Fake extends HttpsURLConnection {
        final ByteArrayOutputStream data=new ByteArrayOutputStream();
        Fake(URL url){super(url);}
        public void connect(){}
        public void disconnect(){if(sent.size()==1)discarded.run();}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public OutputStream getOutputStream()throws IOException{
            if(url.getHost().equals("api.commandcode.ai")){
                assert url.toString().equals("https://api.commandcode.ai/provider/v1/chat/completions");
                assert "1".equals(getRequestProperty("x-cmd-zdr"))&&getRequestProperty("CommandCode-Session-Id")!=null;
                assert getRequestProperty("x-api-key")==null&&getRequestProperty("anthropic-version")==null;
                assert getRequestProperty("Authorization").equals("Bearer offline-fixture");
            }else{
                assert url.getHost().equals("test.invalid");
                assert getRequestProperty("x-cmd-zdr")==null&&getRequestProperty("CommandCode-Session-Id")==null;
                assert !getRequestProperties().toString().contains("offline-fixture");
            }
            assert !getInstanceFollowRedirects();
            sent.add(this);
            if(Integer.valueOf(-1).equals(codes.peek())){
                codes.remove();
                throw new UnknownHostException();
            }
            return data;
        }
        public int getResponseCode(){
            if(revoke)DeviceKey.version++;
            return codes.isEmpty()?(limited&&sent.size()==2?429:200):codes.remove();
        }
        public String getHeaderField(String key){return "Retry-After".equals(key)?retryAfter:null;}
        public InputStream getInputStream(){return new ByteArrayInputStream(replies.remove().getBytes(UTF_8));}
        JSONObject packet()throws Exception{return new JSONObject(data.toString(UTF_8));}
    }
    static void offline(){
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            protected URLConnection openConnection(URL u){throw new AssertionError("unexpected route");}
            protected URLConnection openConnection(URL u,Proxy p){assert p==Proxy.NO_PROXY;return new Fake(u);}
        });
    }
    static String answer(String content)throws Exception{
        JSONObject choice=new JSONObject().put("finish_reason","stop").put("message",new JSONObject().put("content",content));
        return new JSONObject().put("model",ReplyTransport.MODEL).put("choices",new JSONArray().put(choice)).toString();
    }
    private static final class Trace implements ReplyTransport.Probe {
        String packet="",result="",selected="";
        public void memory(int n,int pairs,String notes){}
        public void written(){}
        public void prepared(byte[] data,int frames,String model,String notes){
            packet=new String(data,UTF_8);selected=model;
        }
        public void answered(String response){result=response;}
    }
    private static void endpoints()throws Exception{
        String base="https://test.invalid";
        assert Provider.endpoint("openai",base+"/").equals(base+"/v1/chat/completions");
        assert Provider.endpoint("anthropic","HTTPS://TEST.INVALID:443/vendor/v1/").equals(base+"/vendor/v1/messages");
        assert Provider.endpoint("openai",base+":9443/chat/completions").equals(base+":9443/chat/completions");
        for(String bad:List.of("","http://test.invalid","https:///v1","https://user@test.invalid",
                base+"/v1/messages",base+"/v1?token=a",base+"/v1#x",base+"/%2f/v1",base+"/foo/../v1",
                base+"/./v1",base+"/../v1",base+"//v1",base+"\\@proxy.invalid/v1",base+":0",base+":90000",
                base+":",base+"/chat/completions/more","https://test.invalid\r\nmore")){
            try{Provider.endpoint("openai",bad);throw new AssertionError("accepted invalid destination");}
            catch(IOException expected){}
        }
        for(String type:List.of("command","unknown")){
            try{new Provider(type,base,"test","demo-fixture");throw new AssertionError("route replaced");}
            catch(IOException expected){}
        }
        for(String bad:List.of("","https://test.invalid","x\r\nmore","sk-example-fake")){
            try{Provider.model("anthropic",bad);throw new AssertionError("bad model");}
            catch(IOException expected){}
        }
        for(String bad:List.of("","demo\r\nanother","with spaces","rc-outdated")){
            try{new Provider("openai",base,"test",bad);throw new AssertionError("bad credential");}
            catch(IOException expected){}
        }
    }
    private static void compatible(String type)throws Exception{
        boolean claude=type.equals(Provider.ANTHROPIC);
        var app=new ProviderCheck();
        String model=claude?"test-claude":"test-chat",key="demo-"+type;
        app.alternate=new Provider(type,"https://test.invalid/vendor/v1",model,key);
        String line="{\"mood\":\"讲解\",\"line\":\"桥就在前面。\"}";
        var usage=new JSONObject().put("headers",key);
        JSONObject raw;
        if(claude){
            usage.put("input_tokens",4).put("output_tokens",5).put("cache_read_input_tokens",6)
                .put("cache_creation_input_tokens",7);
            JSONArray blocks=new JSONArray().put(new JSONObject().put("type","thinking").put("thinking",key));
            for(String s:List.of(line.substring(0,8),line.substring(8)))
                blocks.put(new JSONObject().put("type","text").put("text",s));
            raw=new JSONObject().put("model",model+"-20251123").put("role","assistant")
                .put("stop_reason","end_turn").put("content",blocks);
        }else{
            usage.put("prompt_tokens",17).put("completion_tokens",5).put("total_tokens",22);
            raw=new JSONObject(answer(line)).put("model",model+"-2025-11-23");
        }
        raw.put("usage",usage).put("id",key).put("endpoint",app.alternate.endpoint);
        var agent=new PocketAgent(app);
        var net=new ReplyTransport(false,false);
        var trace=new Trace();
        net.probe=trace;
        sent.clear();codes.clear();replies.clear();discarded=()->{};retryAfter=null;
        replies.add(raw.toString());codes.add(503);
        byte[] latest={-1,-40,2,3},previous={-1,-40,1,2};
        var clip=new WatchMoment(false,"小桥","sample",5000,true,1,"","");
        var turn=agent.reply(clip.title,"有什么变化",latest,previous,null,null,false,net,()->true,clip);
        assert turn.spoken.equals("讲解|桥就在前面。")&&sent.size()==2&&replies.isEmpty();
        assert Arrays.equals(sent.get(0).data.toByteArray(),sent.get(1).data.toByteArray());
        String log=trace.packet+trace.result+net.timing();
        assert trace.selected.equals(model)&&!log.contains(key)&&!log.contains("test.invalid")&&!log.contains("headers");
        assert new JSONObject(trace.result).getJSONObject("usage").getInt("total_tokens")==22;
        assert new JSONObject(trace.packet).getJSONArray("messages").getJSONObject(0).getString("role").equals("system");
        for(Fake post:sent){
            assert post.getURL().toString().equals(app.alternate.endpoint);
            assert !post.getInstanceFollowRedirects();
            JSONObject packet=post.packet();
            assert packet.getString("model").equals(model)&&!packet.getBoolean("stream");
            assert !packet.has("reasoning_effort")&&!packet.has("temperature")&&!packet.toString().contains(key);
            JSONArray m=packet.getJSONArray("messages");
            if(claude){
                assert post.getRequestProperty("Authorization")==null&&post.getRequestProperty("x-api-key").equals(key);
                assert post.getRequestProperty("anthropic-version").equals("2023-06-01");
                assert !packet.has("response_format")&&packet.getInt("max_tokens")>0;
                assert packet.getString("system").contains("JSON")&&m.getJSONObject(0).getString("role").equals("user");
                assert !packet.toString().contains("image_url");
            }else{
                assert post.getRequestProperty("Authorization").equals("Bearer "+key);
                assert post.getRequestProperty("x-api-key")==null&&post.getRequestProperty("anthropic-version")==null;
                assert !packet.has("max_tokens")&&packet.getInt("max_completion_tokens")>0;
                assert m.getJSONObject(0).getString("role").equals("system")&&packet.has("response_format");
            }
            JSONArray parts=m.getJSONObject(m.length()-1).getJSONArray("content");
            assert parts.length()==3&&parts.getJSONObject(2).getString("type").equals("text");
            for(int i=0;i<2;i++){
                JSONObject part=parts.getJSONObject(i);
                String image=Base64.getEncoder().encodeToString(i==0?previous:latest);
                if(claude){
                    JSONObject source=part.getJSONObject("source");
                    assert part.getString("type").equals("image")&&source.getString("type").equals("base64");
                    assert source.getString("media_type").equals("image/jpeg")&&source.getString("data").equals(image);
                }else assert part.getJSONObject("image_url").getString("url").equals("data:image/jpeg;base64,"+image);
            }
        }
        for(String mode:List.of("wrong-model","redirect","refusal","echo","truncated","credential-change")){
            sent.clear();replies.clear();codes.clear();
            net=new ReplyTransport(false,false);
            trace=new Trace();
            net.probe=trace;
            JSONObject bad=new JSONObject(raw.toString());
            if(mode.equals("wrong-model"))bad.put("model","unexpected");
            if(mode.equals("redirect"))codes.add(307);
            if(mode.equals("credential-change"))codes.add(503);
            discarded=()->{if(mode.equals("credential-change"))DeviceKey.version++;};
            if(claude){
                if(mode.equals("refusal"))bad.put("stop_reason","refusal");
                if(mode.equals("truncated"))bad.put("stop_reason","max_tokens");
                if(mode.equals("echo"))bad.getJSONArray("content").getJSONObject(1).put("text",key);
            }else{
                JSONObject choice=bad.getJSONArray("choices").getJSONObject(0);
                if(mode.equals("refusal"))choice.getJSONObject("message").put("refusal","declined");
                if(mode.equals("truncated"))choice.put("finish_reason","length");
                if(mode.equals("echo"))choice.getJSONObject("message").put("content",key);
            }
            if(codes.isEmpty())replies.add(bad.toString());
            try{
                agent.reply("小桥","在吗",null,null,null,null,false,net,()->true);
                throw new AssertionError(mode);
            }catch(IOException expected){
                assert !PocketAgent.publicMessage(expected).contains(key)&&sent.size()==1&&trace.result.isEmpty():mode;
            }
        }
        discarded=()->{};
        System.out.println("PASS "+type+" isolated route, dual images, dated model, usage, diagnostics, rejection and retry");
    }
    // Errors are injected after the first request, with no fake timeout or
    // outside service deciding whether a duplicate upload is safe.
    private static void repairs(String good)throws Exception{
        revoke=limited=false;
        var cases=List.of("chat","game","film","cancel","seek","key-change","old-frame","large",
            "refusal","unauthorized","denied","rate","film-rate","film-seek","opening-rate","opening-busy","server-rate","malformed-rate","resubmit",
            "ambient","recap","lost","gateway-timeout","server-error","twice","damaged","missing",
            "truncated","reconnect-then-empty","empty-then-gateway","gateway-then-busy","unsafe","ocr","film-stub","film-stub-seek","film-nested");
        for(String mode:cases){
            sent.clear();replies.clear();codes.clear();
            var host=new ProviderCheck();
            var agent=new PocketAgent(host);
            boolean aside=mode.equals("ambient");
            var net=new ReplyTransport(aside,mode.equals("recap"),mode.equals("resubmit"));
            boolean[] live={true};
            retryAfter=null;
            discarded=()->{};
            boolean repaired=List.of("chat","game","film","film-rate","opening-rate","damaged","missing","film-stub").contains(mode);
            boolean video=mode.startsWith("film")||mode.equals("seek");
            net.atOpening=mode.startsWith("opening-");
            var clip=video?new WatchMoment(false,"风筝","item",5000,true,1,"",""):null;
            byte[] frame=null;
            if(video||net.atOpening||aside||List.of("game","old-frame","large","ocr").contains(mode)){
                frame=new byte[mode.equals("large")?400_000:8];
                frame[0]=-1;frame[1]=-40;
            }
            switch(mode){
                case "cancel" -> discarded=agent::cancel;
                case "seek" -> discarded=()->live[0]=false;
                case "key-change" -> discarded=()->DeviceKey.version++;
                case "old-frame" -> discarded=()->{
                    try{Thread.sleep(2550);}catch(InterruptedException error){throw new AssertionError(error);}
                };
                case "server-rate" -> retryAfter="58";
                case "malformed-rate" -> retryAfter="later";
                case "film" -> retryAfter="1";
                case "refusal" -> replies.add(answer("").replace("\"content\":","\"refusal\":\"no\",\"content\":"));
                case "damaged" -> replies.add(answer("{\"mood\":\"开心\",\"line\":\"快"));
                case "film-stub","film-stub-seek" -> {
                    replies.add(answer("{\"type\":\"json_object\",\"reply\":\"{\"}"));
                    if(mode.endsWith("-seek"))discarded=()->live[0]=false;
                }
                case "film-nested" -> replies.add(answer("{\"type\":\"json_object\",\"reply\":\"declined\"}"));
                case "missing" -> replies.add(answer("{\"mood\":\"倾听\"}"));
                case "truncated" -> replies.add("{\"model\":\""+ReplyTransport.MODEL+"\",");
                case "unsafe" -> replies.add(answer("{\"mood\":\"讲解\",\"line\":\"https://example.invalid\"}"));
                case "ocr" -> replies.add(answer("{\"language\":\"中文\",\"seen\":\"\"}"));
                case "empty-then-gateway","reconnect-then-empty" -> replies.add(answer("{}"));
                case "rate","gateway-then-busy","opening-rate","film-rate" -> retryAfter="1";
                case "film-seek" -> {retryAfter="1";discarded=()->live[0]=false;}
                case "opening-busy" -> retryAfter="19";
            }
            switch(mode){
                case "game" -> codes.add(502);
                case "unauthorized" -> codes.add(401);
                case "denied" -> codes.add(403);
                case "rate","film-rate","film-seek","opening-rate","opening-busy" -> codes.add(429);
                case "lost" -> codes.add(408);
                case "gateway-timeout" -> codes.add(504);
                case "server-error" -> codes.add(500);
                case "reconnect-then-empty" -> codes.add(-1);
                case "empty-then-gateway" -> codes.addAll(List.of(200,502));
                case "gateway-then-busy" -> codes.addAll(List.of(502,429));
                case "twice" -> codes.addAll(List.of(502,503));
                default -> {if(replies.isEmpty())codes.add(503);}
            }
            if(repaired)replies.add(good);
            PocketAgent.Turn turn=null;
            String error="";
            try{
                turn=agent.reply(video?clip.title:"渡口",aside?"":mode.equals("ocr")?"念一下这句":"聊聊吧",
                    frame,null,null,null,aside,net,()->live[0],clip);
            }catch(IOException failure){
                error=PocketAgent.publicMessage(failure);
                assert !error.contains("Command Code")&&!error.contains(host.credential):mode;
            }
            assert mode.equals("rate")==error.startsWith("CMD_429:"):mode;
            if(mode.equals("denied")){
                assert !error.contains("密钥")&&!agent.canWatch(true,false);
            }
            if(mode.equals("unauthorized"))assert error.contains("密钥");
            assert repaired==(turn!=null&&turn!=PocketAgent.SKIP):mode;
            if(repaired)assert turn.spoken.equals("关心|陪你坐会儿。"):mode;
            int attempts=repaired||List.of("twice","empty-then-gateway","reconnect-then-empty","gateway-then-busy").contains(mode)?2:1;
            assert codes.isEmpty()&&replies.isEmpty()&&sent.size()==attempts:mode+" requests="+sent.size();
            if(attempts>1){
                Fake first=sent.get(0),second=sent.get(1);
                assert first.data.size()==0||Arrays.equals(first.data.toByteArray(),second.data.toByteArray()):mode;
                assert first.getRequestProperty("CommandCode-Session-Id").equals(second.getRequestProperty("CommandCode-Session-Id"));
                assert second.getConnectTimeout()+second.getReadTimeout()<=10500:mode;
            }
        }
        System.out.println("PASS repair cases="+cases.size()+" chat/game/film, budget, live source, key swap, cancellation, rate limits");
    }
    public static void main(String[] args)throws Exception{
        offline();
        String primary="deepseek/deepseek-v4.1-flash",vision="deepseek/deepseek-v4-flash-vision-exp";
        String selected=args.length==0?primary:args[0];
        String other=selected.equals(primary)?vision:primary;
        // Malformed or conflicting gestures never swallow a valid spoken line.
        for(String cue:List.of("5","0","4","-1","8","5.5","true","null","\"5\"")){
            var host=new ProviderCheck();
            var agent=new PocketAgent(host);
            replies.add(answer("{\"mood\":\"关心\",\"line\":\"缓缓。\",\"cue\":"+cue+"}"));
            var response=agent.reply("渡口","我有点累",null,null,null,null,false,new ReplyTransport(false,false),()->true);
            assert response.spoken.equals("关心|缓缓。")&&response.performance.cue==(cue.equals("5")?5:cue.equals("8")?8:0):cue;
        }
        {
            var agent=new PocketAgent(new ProviderCheck());
            replies.add(answer("{\"旧约\":\"停在山顶\",\"现在\":\"小鲸留在山腰\","
                    +"\"轮到\":\"都不用\",\"mood\":\"吐槽\",\"line\":\"哪儿就到顶啦。\",\"cue\":4}"));
            var response=agent.reply("山路","该学猫叫了吧？",null,null,null,null,false,new ReplyTransport(false,false),()->true);
            assert response.spoken.equals("吐槽|哪儿就到顶啦。")&&response.performance.cue==4;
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
        // A name-only video question shouldn't voice a spoiler in the next clause.
        String who="屏幕上这位是谁呀？", name="顾缘啊", spoiler="后来她会接管工坊";
        String draft=answer(new JSONObject().put("line",name+"，"+spoiler+"。").put("mood","讲解")
            .put("beats",new JSONArray().put(new JSONObject().put("word","后来她").put("mood","惊讶"))).toString());
        var identity=PocketAgent.parse(draft,false,PocketAgent.Input.VIDEO,who);
        assert identity.spoken.equals("讲解|"+name+"。")&&identity.performance.beats.length()==0;
        String extra=answer(new JSONObject().put("line","顾缘啊，这会儿还是个学徒，没出师呢。").put("mood","讲解").toString());
        assert PocketAgent.parse(extra,false,PocketAgent.Input.VIDEO,"屏幕上这个人是谁？").spoken.equals("讲解|顾缘啊。");
        assert PocketAgent.parse(draft,false,PocketAgent.Input.VIDEO,"她是谁，后来做了什么？").spoken.contains(spoiler);
        assert PocketAgent.parse(draft,false,PocketAgent.Input.TEXT,who).spoken.contains(spoiler);
        for(String unsure:List.of("嗯，是顾缘呀。","你说的那位，叫顾缘。","顾缘，也可能是她姐姐。","看不清，你说哪一位？","我猜是顾缘，但我不确定。")){
            String raw=answer(new JSONObject().put("line",unsure).put("mood","思考").toString());
            assert PocketAgent.parse(raw,false,PocketAgent.Input.VIDEO,who).spoken.endsWith(unsure);
        }
        String explanation="他特意跑到山顶架好三脚架，把没摘镜头盖的相机对着天，等到天亮才看见盖子还在。观众说等了个寂寞，就是笑他守了一整夜，连一颗流星也没拍到，倒把日出等来了。";
        assert explanation.length()>64;
        String explained=answer(new JSONObject().put("line",explanation).put("mood","讲解").put("seen","后来的人").toString());
        JSONArray initialFrame=new JSONArray().put("第一位提议再加半勺。");
        for(Object next:new Object[]{"第二位只想少放些花。",new JSONObject(),JSONObject.NULL}){
            String pair=answer(new JSONObject().put("line","我也看到了。").put("mood","倾听")
                .put("seen",new JSONArray(initialFrame.toString()).put(next)).toString());
            String note=PocketAgent.parse(pair,false,PocketAgent.Input.VIDEO,"谁这么说？").excerpt();
            assert note.equals(next instanceof String?initialFrame.getString(0)+next:""):note;
            assert PocketAgent.parse(pair,false,PocketAgent.Input.VIDEO_TEXT,"之前谁说的？").excerpt().isEmpty();
        }
        String fragmented=answer(new JSONObject().put("line","看不清。").put("mood","倾听")
            .put("seen",new JSONArray().put("一块招牌，htt").put("ps://example.org")).toString());
        assert PocketAgent.parse(fragmented,false,PocketAgent.Input.VIDEO,"招牌呢？").excerpt().isEmpty();
        for(PocketAgent.Input input:List.of(PocketAgent.Input.VIDEO_TEXT,PocketAgent.Input.VIDEO)){
            PocketAgent.Turn heard=PocketAgent.parse(explained,false,input,"那句是什么意思？");
            assert heard.spoken.equals("讲解|"+explanation);
            assert heard.excerpt().isEmpty()==(input==PocketAgent.Input.VIDEO_TEXT);
            assert PocketAgent.parse(explained,true,input,"").spoken.equals("安静");
            try{
                String tooLong=answer(new JSONObject().put("line",explanation+explanation).toString());
                PocketAgent.parse(tooLong,false,input,"怎么讲？");
                throw new AssertionError("oversize video answer");
            }catch(PocketAgent.Notice expected){}
        }
        String line=answer("{\"mood\":\"关心\",\"line\":\"陪你坐会儿。\"}");
        for(String mode:List.of("ok","empty","format-echo","object-echo","twice","wrong-model","refusal","old-key","filtered","quiet","quiet-draft","replace","resubmit","empty-busy")){
            ProviderCheck host=new ProviderCheck();
            PocketAgent agent=new PocketAgent(host);
            boolean quiet=mode.startsWith("quiet");
            revoke=mode.equals("replace");limited=mode.equals("empty-busy");
            sent.clear();replies.clear();
            switch(mode){
                case "replace","resubmit","empty-busy" -> replies.add(answer("{}"));
                case "empty" -> {replies.add(answer("{ }"));replies.add(line);}
                case "object-echo" -> {replies.add(answer("{\"type\": \"object\"}"));replies.add(line);}
                case "format-echo" -> {replies.add(answer("{\"type\":\"json_object\"}"));replies.add(line);}
                case "twice" -> {replies.add(answer("{}"));replies.add(answer(""));}
                case "wrong-model" -> replies.add(line.replace(ReplyTransport.MODEL,other));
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
            assert replies.size()==(revoke?1:0):mode;
            boolean repaired=mode.equals("empty")||mode.endsWith("-echo");
            assert sent.size()==(mode.equals("old-key")?0:repaired||mode.equals("twice")||limited?2:1):mode;
            if(sent.size()==2)assert Arrays.equals(sent.get(0).data.toByteArray(),sent.get(1).data.toByteArray());
            if(quiet)assert turn.spoken.equals("安静")&&turn.seen.equals("暂停");
            else if(mode.equals("ok")||repaired)assert turn.spoken.equals("关心|陪你坐会儿。");
            else assert turn==null:mode;
            for(Fake post:sent){
                JSONObject packet=post.packet();
                assert packet.getString("model").equals(selected);
                assert packet.getJSONArray("messages").getJSONObject(0).getString("content").contains("JSON");
                assert !packet.toString().contains(host.credential);
            }
        }
        System.out.println("PASS provider "+selected+" credentials, request, response model, empty retry, refusal and silence");
        repairs(line);
        endpoints();
        compatible(Provider.OPENAI);
        compatible(Provider.ANTHROPIC);
    }
}
