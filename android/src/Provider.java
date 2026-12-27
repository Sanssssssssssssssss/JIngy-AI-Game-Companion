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

    // Keep the existing role and image ordering for local redaction and
    // diagnostics. Convert the wire copy only after that projection is made.
    JSONObject request(JSONArray messages,int limit)throws JSONException{
        JSONObject body=new JSONObject().put("model",model).put("stream",false).put("messages",messages);
        if(OPENAI.equals(type))return body.put("max_completion_tokens",limit)
            .put("response_format",new JSONObject().put("type","json_object"));
        return body.put("max_tokens",limit);
    }
    JSONObject wire(JSONObject body)throws JSONException{
        if(!ANTHROPIC.equals(type))return body;
        JSONArray messages=body.getJSONArray("messages"),turns=new JSONArray();
        JSONObject first=messages.getJSONObject(0);
        if(!"system".equals(first.getString("role")))throw new JSONException("system");
        for(int i=1;i<messages.length();i++){
            JSONObject turn=messages.getJSONObject(i);
            String role=turn.getString("role");
            if(!"user".equals(role)&&!"assistant".equals(role))throw new JSONException("role");
            if(turn.get("content") instanceof String){turns.put(turn);continue;}
            JSONArray parts=turn.getJSONArray("content"),blocks=new JSONArray();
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
            turns.put(new JSONObject().put("role",role).put("content",blocks));
        }
        return body.put("system",first.getString("content")).put("messages",turns);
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
    // Diagnostics get only the assistant text and measured counts. Ignore
    // thinking and provider-specific headers, IDs and metadata.
    JSONObject response(JSONObject raw)throws JSONException{
        if(!raw.isNull("error"))throw new JSONException("error");
        String text;
        JSONObject counts=raw.optJSONObject("usage");
        if(ANTHROPIC.equals(type)){
            if(!"end_turn".equals(raw.opt("stop_reason"))||!"assistant".equals(raw.opt("role")))
                throw new JSONException("incomplete");
            JSONArray parts=raw.getJSONArray("content");
            StringBuilder answer=new StringBuilder();
            boolean found=false;
            for(int i=0;i<parts.length();i++){
                JSONObject part=parts.getJSONObject(i);
                String kind=part.getString("type");
                if("thinking".equals(kind)||"redacted_thinking".equals(kind))continue;
                if(!"text".equals(kind)||!(part.opt("text") instanceof String))throw new JSONException("block");
                answer.append(part.getString("text"));found=true;
            }
            if(!found)throw new JSONException("text");
            text=answer.toString();
            if(counts!=null)counts=usage(counts);
        }else{
            JSONArray choices=raw.getJSONArray("choices");
            JSONObject choice=choices.getJSONObject(0),message=choice.getJSONObject("message");
            if(choices.length()!=1||!"stop".equals(choice.opt("finish_reason"))||
                !message.isNull("refusal")||!message.isNull("tool_calls")||!message.isNull("function_call")||
                !(message.opt("content") instanceof String))throw new JSONException("incomplete");
            text=message.getString("content");
            if(counts!=null){
                JSONObject filtered=new JSONObject();
                for(String field:new String[]{"prompt_tokens","completion_tokens","total_tokens"}){
                    long n=count(counts,field);
                    if(n>=0)filtered.put(field,n);
                }
                counts=filtered;
            }
        }
        if(text.contains(endpoint)||key.length()>=8&&text.contains(key))throw new JSONException("sensitive");
        JSONObject choice=new JSONObject().put("finish_reason","stop").put("message",new JSONObject().put("content",text));
        return new JSONObject().put("model",model).put("choices",new JSONArray().put(choice)).put("usage",counts);
    }
}
