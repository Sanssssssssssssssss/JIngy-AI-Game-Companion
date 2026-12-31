package cn.xiaojing.duo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Offline round trip: frame, parallel tool calls, both results, then a spoken line. */
public final class AgentProviderCheck {
    private static final String MARK="test-secret-never-emit";

    private static JSONObject message(String role,Object content)throws JSONException{
        return new JSONObject().put("role",role).put("content",content);
    }

    private static JSONObject chat(Provider p,JSONObject reply,String finish)throws JSONException{
        JSONObject choice=new JSONObject().put("message",reply).put("finish_reason",finish);
        return new JSONObject().put("model",p.model).put("choices",new JSONArray().put(choice))
            .put("usage",new JSONObject().put("total_tokens",19).put("headers",MARK));
    }

    private static void check(Provider p)throws Exception{
        boolean claude=p.type.equals(Provider.ANTHROPIC);
        JSONArray calls=new JSONArray(),tools=new JSONArray();
        for(String name:new String[]{"search","recall"}){
            JSONObject schema=new JSONObject().put("type","object");
            tools.put(new JSONObject().put("type","function").put("function",new JSONObject()
                .put("name",name).put("description","查找").put("parameters",schema)));
            JSONObject input=new JSONObject().put("query","白鲸");
            if(claude)calls.put(new JSONObject().put("type","tool_use").put("name",name)
                .put("input",input).put("id","id-"+name));
            else calls.put(new JSONObject().put("type","function").put("id","id-"+name)
                .put("function",new JSONObject().put("name",name).put("arguments",input.toString())));
        }
        JSONObject raw=claude?message("assistant",calls).put("model",p.model+"-20251123").put("stop_reason","tool_use")
            .put("usage",new JSONObject().put("input_tokens",7).put("output_tokens",3).put("cache_read_input_tokens",9)):
            chat(p,message("assistant",JSONObject.NULL).put("tool_calls",calls).put("reasoning_content",MARK),"tool_calls");
        raw.put("headers",MARK);
        JSONObject first=p.agentResponse(raw);
        assert !first.toString().contains(MARK);
        assert first.getJSONObject("usage").getInt("total_tokens")==19;
        JSONObject assistant=first.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
        assert assistant.getString("role").equals("assistant")&&assistant.isNull("content");
        JSONArray content=new JSONArray()
            .put(new JSONObject().put("type","image_url").put("image_url",new JSONObject().put("url","data:image/jpeg;base64,/9g=")))
            .put(new JSONObject().put("type","text").put("text","刚才那只哪来的？"));
        JSONArray messages=new JSONArray().put(message("system","陪我一起玩")).put(message("user",content)).put(assistant);
        for(int i=0;i<2;i++){
            JSONObject call=assistant.getJSONArray("tool_calls").getJSONObject(i);
            JSONObject fn=call.getJSONObject("function");
            assert new JSONObject(fn.getString("arguments")).getString("query").equals("白鲸");
            String name=fn.getString("name");
            assert call.getString("id").equals("id-"+name);
            messages.put(message("tool","来自"+name).put("tool_call_id",call.getString("id")));
        }
        JSONObject input=new JSONObject().put("model",p.model).put("tools",tools).put("stream",false)
            .put("reasoning_effort","off").put("max_tokens",2048).put("messages",messages);
        String original=input.toString();
        JSONObject wire=p.agentRequest(input);
        assert input.toString().equals(original)&&!wire.toString().contains(MARK);
        if(claude){
            assert wire.getString("system").equals("陪我一起玩")&&!wire.has("reasoning_effort");
            assert wire.getJSONArray("tools").getJSONObject(1).has("input_schema");
            JSONArray turns=wire.getJSONArray("messages");
            assert turns.length()==3;
            assert turns.getJSONObject(0).getJSONArray("content").getJSONObject(0)
                .getJSONObject("source").getString("data").equals("/9g=");
            assert turns.getJSONObject(2).getString("role").equals("user");
            for(int i=0;i<2;i++){
                JSONObject call=turns.getJSONObject(1).getJSONArray("content").getJSONObject(i);
                JSONObject result=turns.getJSONObject(2).getJSONArray("content").getJSONObject(i);
                assert call.getString("type").equals("tool_use")&&result.getString("type").equals("tool_result");
                assert call.getString("id").equals(result.getString("tool_use_id"));
                assert result.getString("content").equals("来自"+call.getString("name"));
            }
        }else if(p.type.equals(Provider.OPENAI)){
            assert !wire.has("reasoning_effort")&&wire.getInt("max_completion_tokens")==2048&&!wire.has("max_tokens");
            assert p.agentRequest(input.put("reasoning_effort","high")).getString("reasoning_effort").equals("high");
            assert wire.getJSONArray("messages").length()==5&&wire.getJSONArray("tools").length()==2;
        }else assert wire.toString().equals(original);
        JSONObject finalTurn=claude?message("assistant",new JSONArray()
            .put(new JSONObject().put("type","thinking").put("thinking",MARK))
            .put(new JSONObject().put("type","text").put("text","从北边来。")))
            .put("model",p.model).put("stop_reason","end_turn"):
            chat(p,message("assistant","从北边来。").put("reasoning_content",MARK),"stop");
        String spoken=p.agentResponse(finalTurn).toString();
        assert spoken.contains("从北边来。")&&!spoken.contains(MARK);
        // An interrupted search can contain sensitive or invalid partial JSON.
        // It must reach the meter, never the tool executor.
        JSONObject clipped=new JSONObject(raw.toString());
        if(claude)clipped.put("stop_reason","max_tokens").getJSONArray("content")
                .getJSONObject(0).put("input",MARK);
        else clipped.getJSONArray("choices").getJSONObject(0).put("finish_reason","length")
                .getJSONObject("message").getJSONArray("tool_calls").getJSONObject(0)
                .getJSONObject("function").put("arguments","{"+MARK);
        JSONObject stopped=p.agentResponse(clipped);
        assert stopped.getJSONObject("usage").getInt("total_tokens")==19;
        assert !stopped.toString().contains(MARK);
        JSONObject end=stopped.getJSONArray("choices").getJSONObject(0);
        assert end.getString("finish_reason").equals("length")&&!end.getJSONObject("message").has("tool_calls");
        if(claude)calls.getJSONObject(0).getJSONObject("input").put("query",MARK);
        else calls.getJSONObject(0).getJSONObject("function").put("arguments",new JSONObject().put("query",MARK).toString());
        try{p.agentResponse(raw);throw new AssertionError("credential echo in arguments");}
        catch(JSONException expected){assert !expected.getMessage().contains(MARK);}
    }

    public static void main(String[] args)throws Exception{
        check(Provider.command(MARK));
        check(new Provider(Provider.OPENAI,"https://example.invalid/v1","chat-model",MARK));
        check(new Provider(Provider.ANTHROPIC,"https://example.invalid/v1","claude-model",MARK));
        System.out.println("PASS offline agent provider tools, images, metering, parallel results and redaction");
    }
}
