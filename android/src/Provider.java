package cn.xiaojing.duo;

import java.io.IOException;
import java.net.Proxy;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One immutable credential, destination and wire format, including on a retry. */
final class Provider implements ReplyTransport.Route {
    static final String COMMAND="command", OPENAI="openai", ANTHROPIC="anthropic";
    final String type,endpoint,model,key;

    static Provider command(String key)throws IOException{
        return new Provider(COMMAND,ReplyTransport.ENDPOINT,ReplyTransport.MODEL,key);
    }
    Provider(String type,String endpoint,String model,String key)throws IOException{
        this.type=type;
        this.endpoint=endpoint(type,endpoint);
        this.model=model(type,model);
        if(key==null||key.startsWith("rc-")||!key.matches(COMMAND.equals(type)?
                "[A-Za-z0-9._~-]{12,256}":"[!-~]{1,1024}"))throw new IOException();
        if(key.length()>=8&&(this.model.contains(key)||this.endpoint.contains(key)))throw new IOException();
        this.key=key;
    }

    static String endpoint(String type,String raw)throws IOException{
        if(COMMAND.equals(type)){
            if(!ReplyTransport.ENDPOINT.equals(raw))throw new IOException();
            return ReplyTransport.ENDPOINT;
        }
        if(!OPENAI.equals(type)&&!ANTHROPIC.equals(type)||raw==null||raw.length()>512)throw new IOException();
        String address=raw.trim();
        if(!address.matches("(?i)https://[a-z0-9.\\-\\[\\]:]+(?:/[a-z0-9._~-]+)*/?"))throw new IOException();
        try{
            URI uri=new URI(address);
            String host=uri.getHost();
            int port=uri.getPort();
            if(host==null||uri.getRawAuthority().endsWith(":")||port==0||port>65535)throw new IOException();
            String path=uri.getRawPath();
            if(path.contains("/./")||path.contains("/../"))throw new IOException();
            if(path.endsWith("/"))path=path.substring(0,path.length()-1);
            String suffix=OPENAI.equals(type)?"/chat/completions":"/messages";
            if(path.isEmpty())path="/v1";
            if(path.endsWith("/v1"))path+=suffix;
            if(!path.endsWith(suffix))throw new IOException();
            return "https://"+host.toLowerCase(Locale.ROOT)+(port<0||port==443?"":":"+port)+path;
        }catch(URISyntaxException malformed){throw new IOException();}
    }
    static String model(String type,String raw)throws IOException{
        if(COMMAND.equals(type)){
            if(!ReplyTransport.MODEL.equals(raw))throw new IOException();
            return ReplyTransport.MODEL;
        }
        if(!OPENAI.equals(type)&&!ANTHROPIC.equals(type)||raw==null)throw new IOException();
        String name=raw.trim();
        if(!name.matches("[a-zA-Z0-9][a-zA-Z0-9_.:/@-]{0,159}")||name.contains("//")||
                name.matches("(?i)(?:sk-|rc-|user_).*"))throw new IOException();
        return name;
    }
    String label(){return COMMAND.equals(type)?"DeepSeek":OPENAI.equals(type)?"OpenAI":"Anthropic";}
    String window(){return COMMAND.equals(type)?"commandcode-window":type+"-window";}

    @Override public HttpsURLConnection open(String requestId)throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)URI.create(endpoint).toURL().openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);
        if(ANTHROPIC.equals(type)){
            c.setRequestProperty("x-api-key",key);
            c.setRequestProperty("anthropic-version","2023-06-01");
        }else{
            c.setRequestProperty("Authorization","Bearer "+key);
            if(COMMAND.equals(type)){
                c.setRequestProperty("CommandCode-Session-Id",requestId);
                c.setRequestProperty("x-cmd-zdr","1");
            }
        }
        return c;
    }

    // AIRI keeps a Chat Completions transcript. Only the HTTP boundary
    // translates it, so a tool result has the same ID on every provider.
    JSONObject agentRequest(JSONObject packet)throws JSONException{
        if(!model.equals(packet.opt("model")))throw new JSONException("model");
        if(COMMAND.equals(type))return packet;
        int limit=packet.getInt("max_tokens");
        JSONArray messages=packet.getJSONArray("messages"),tools=packet.optJSONArray("tools");
        JSONObject body=new JSONObject().put("model",model).put("stream",false);
        if(OPENAI.equals(type)){
            body.put("messages",messages).put("max_completion_tokens",limit);
            if(tools!=null)body.put("tools",tools);
            if("high".equals(packet.opt("reasoning_effort")))body.put("reasoning_effort","high");
            return body;
        }
        if(tools!=null&&tools.length()>0){
            JSONArray list=new JSONArray();
            for(int i=0;i<tools.length();i++){
                JSONObject f=tools.getJSONObject(i).getJSONObject("function");
                list.put(new JSONObject().put("name",f.getString("name")).put("description",f.optString("description"))
                    .put("input_schema",f.getJSONObject("parameters")));
            }
            body.put("tools",list);
        }
        StringBuilder system=new StringBuilder();
        JSONArray turns=new JSONArray(),results=null;
        for(int i=0;i<messages.length();i++){
            JSONObject turn=messages.getJSONObject(i);
            String role=turn.getString("role");
            if("system".equals(role)){
                if(system.length()>0)system.append("\n");
                system.append(turn.getString("content"));
                continue;
            }
            // Parallel calls require all tool results in the next user turn.
            if("tool".equals(role)){
                if(results==null){
                    results=new JSONArray();
                    turns.put(new JSONObject().put("role","user").put("content",results));
                }
                results.put(new JSONObject().put("type","tool_result").put("tool_use_id",turn.getString("tool_call_id"))
                    .put("content",turn.getString("content")));
                continue;
            }
            results=null;
            if(!"user".equals(role)&&!"assistant".equals(role))throw new JSONException("role");
            JSONArray blocks=claudeContent(turn.opt("content"));
            JSONArray calls=turn.optJSONArray("tool_calls");
            if(calls!=null)for(int j=0;j<calls.length();j++){
                JSONObject call=calls.getJSONObject(j),fn=call.getJSONObject("function");
                blocks.put(new JSONObject().put("type","tool_use").put("id",call.getString("id"))
                    .put("name",fn.getString("name")).put("input",new JSONObject(fn.getString("arguments"))));
            }
            turns.put(new JSONObject().put("role",role).put("content",blocks));
        }
        if(system.length()>0)body.put("system",system.toString());
        return body.put("max_tokens",limit).put("messages",turns);
    }

    private static JSONArray claudeContent(Object content)throws JSONException{
        JSONArray blocks=new JSONArray();
        if(content==null||content==JSONObject.NULL||"".equals(content))return blocks;
        if(content instanceof String)return blocks.put(new JSONObject().put("type","text").put("text",content));
        if(!(content instanceof JSONArray))throw new JSONException("content");
        JSONArray parts=(JSONArray)content;
        for(int j=0;j<parts.length();j++){
            JSONObject part=parts.getJSONObject(j);
            if("text".equals(part.getString("type"))){blocks.put(part);continue;}
            if(!"image_url".equals(part.getString("type")))throw new JSONException("part");
            String url=part.getJSONObject("image_url").getString("url"),prefix="data:image/jpeg;base64,";
            if(!url.startsWith(prefix))throw new JSONException("image");
            JSONObject source=new JSONObject().put("type","base64").put("media_type","image/jpeg")
                .put("data",url.substring(prefix.length()));
            blocks.put(new JSONObject().put("type","image").put("source",source));
        }
        return blocks;
    }

    boolean accepts(String actual){
        if(model.equals(actual))return true;
        // A provider can resolve an alias to its dated snapshot.
        return !COMMAND.equals(type)&&actual.startsWith(model+"-")
            &&actual.substring(model.length()+1).matches("(?:[0-9]{8}|[0-9]{4}-[0-9]{2}-[0-9]{2})");
    }
    private static long count(JSONObject usage,String name){
        Object value=usage.opt(name);
        if(!(value instanceof Integer||value instanceof Long))return -1;
        long n=((Number)value).longValue();
        return n>=0&&n<=Integer.MAX_VALUE?n:-1;
    }
    private static JSONObject usage(JSONObject source)throws JSONException{
        JSONObject result=new JSONObject();
        long input=count(source,"input_tokens"),output=count(source,"output_tokens");
        if(input>=0){
            input+=Math.max(0,count(source,"cache_creation_input_tokens"))+Math.max(0,count(source,"cache_read_input_tokens"));
            if(input<=Integer.MAX_VALUE)result.put("prompt_tokens",input);
        }
        if(output>=0)result.put("completion_tokens",output);
        if(input>=0&&output>=0&&input+output<=Integer.MAX_VALUE)result.put("total_tokens",input+output);
        return result;
    }
    // Carry only spoken text, callable arguments and metering over the WebView
    // bridge. The provider envelope, reasoning blocks and headers stay here.
    JSONObject agentResponse(JSONObject raw)throws JSONException{
        if(!raw.isNull("error")||!accepts(raw.optString("model","")))throw new JSONException("provider");
        JSONObject counts=raw.optJSONObject("usage");
        String text="",stop;
        JSONArray calls=new JSONArray();
        if(ANTHROPIC.equals(type)){
            if(!"assistant".equals(raw.opt("role")))throw new JSONException("role");
            stop=raw.getString("stop_reason");
            if("end_turn".equals(stop))stop="stop";
            else if("tool_use".equals(stop))stop="tool_calls";
            else if("max_tokens".equals(stop))stop="length";
            else throw new JSONException("incomplete");
            JSONArray parts=raw.getJSONArray("content");
            StringBuilder answer=new StringBuilder();
            for(int i=0;!"length".equals(stop)&&i<parts.length();i++){
                JSONObject part=parts.getJSONObject(i);
                String kind=part.getString("type");
                if("thinking".equals(kind)||"redacted_thinking".equals(kind))continue;
                if("tool_use".equals(kind)){
                    calls.put(function(part.getString("id"),part.getString("name"),part.getJSONObject("input")));
                }else if("text".equals(kind)&&part.opt("text") instanceof String)answer.append(part.getString("text"));
                else throw new JSONException("block");
            }
            text=answer.toString();
            if(counts!=null)counts=usage(counts);
        }else{
            JSONArray choices=raw.getJSONArray("choices");
            JSONObject choice=choices.getJSONObject(0),message=choice.getJSONObject("message");
            stop=choice.getString("finish_reason");
            if(choices.length()!=1||!message.isNull("refusal")||!message.isNull("function_call")
                    ||!"assistant".equals(message.optString("role","assistant")))throw new JSONException("incomplete");
            if(!"length".equals(stop)&&!message.isNull("content")){
                if(!(message.opt("content") instanceof String))throw new JSONException("content");
                text=message.getString("content");
            }
            JSONArray tools=message.optJSONArray("tool_calls");
            if(tools!=null&&!"length".equals(stop))for(int i=0;i<tools.length();i++){
                JSONObject call=tools.getJSONObject(i),f=call.getJSONObject("function");
                if(!"function".equals(call.opt("type")))throw new JSONException("function");
                calls.put(function(call.getString("id"),f.getString("name"),new JSONObject(f.getString("arguments"))));
            }
            if(counts!=null){
                JSONObject filtered=new JSONObject();
                for(String field:new String[]{"prompt_tokens","completion_tokens","total_tokens"}){
                    long n=count(counts,field);
                    if(n>=0)filtered.put(field,n);
                }
                counts=filtered;
            }
        }
        boolean usingTools=calls.length()>0;
        // Keep metering on an incomplete generation. Never return fragments or
        // attempt to parse a tool whose argument JSON may have been cut short.
        if(!"length".equals(stop)&&!(usingTools?"tool_calls":"stop").equals(stop))throw new JSONException("incomplete");
        if("stop".equals(stop)&&text.trim().isEmpty())stop="empty";
        if(sensitive(text))throw new JSONException("sensitive");
        JSONObject message=new JSONObject().put("role","assistant").put("content",text.isEmpty()?JSONObject.NULL:text);
        if(usingTools)message.put("tool_calls",calls);
        JSONObject choice=new JSONObject().put("finish_reason",stop).put("message",message);
        return new JSONObject().put("model",model).put("choices",new JSONArray().put(choice)).put("usage",counts);
    }

    private boolean sensitive(String value){
        return value.contains(endpoint)||key.length()>=8&&value.contains(key);
    }
    private JSONObject function(String id,String name,JSONObject args)throws JSONException{
        if(id.isEmpty()||name.isEmpty()||sensitive(id)||sensitive(name))throw new JSONException("tool");
        String encoded=args.toString();
        if(sensitive(encoded.replace("\\/","/")))throw new JSONException("sensitive");
        JSONObject fn=new JSONObject().put("name",name).put("arguments",encoded);
        return new JSONObject().put("type","function").put("id",id).put("function",fn);
    }
}
