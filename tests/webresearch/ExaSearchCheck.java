package cn.xiaojing.duo;

import org.json.JSONException;
import org.json.JSONObject;

/** Recorded wire formats with synthetic article data. No provider account. */
public final class ExaSearchCheck {
    public static void main(String[] args)throws Exception{
        JSONObject search=ExaSearch.request(false,"Harbor walkthrough","Where to find the dock");
        JSONObject params=search.getJSONObject("params");
        assert params.getString("name").equals("web_search_exa");
        assert params.getJSONObject("arguments").getString("objective").endsWith("the dock");
        assert ExaSearch.request(false,"public title","email@example.org")==null;
        assert ExaSearch.request(true,"https://private.local/guide","")==null;
        assert ExaSearch.request(true,"https://example.org/guide","token=example")==null;
        JSONObject read=ExaSearch.request(true,"https://example.org/guide","west door");
        assert read.getJSONObject("params").getJSONObject("arguments").getJSONArray("urls").length()==1;
        String reply="{\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"A\"},"
            +"{\"type\":\"image\",\"data\":\"unused\"},{\"type\":\"text\",\"text\":\"B\"}]}}";
        for(String envelope:new String[]{reply,": ping\r\nevent: message\r\ndata: {\"id\":7}\r\n\r\ndata: "+reply+"\r\n\r\n"}){
            assert ExaSearch.text(ExaSearch.response(envelope).getJSONObject("result")).equals("A\nB");
        }
        try{ExaSearch.response("data: {\"id\":42}");throw new AssertionError("another request's response");}
        catch(JSONException expected){}
        JSONObject refusal=new JSONObject("{\"error\":{\"code\":-32602,\"message\":\"missing title https://help.example.org\"}}");
        String message=ExaSearch.diagnostic(refusal);
        assert message.contains("-32602")&&message.contains("missing title")&&!message.contains("https://");
        refusal.getJSONObject("error").put("message","Bearer abcdef");
        assert !ExaSearch.diagnostic(refusal).contains("abcdef");
        WebResearch cancelled=new WebResearch();
        cancelled.cancel();
        assert "取消".equals(ExaSearch.call(cancelled,false,"Harbor",""));
        System.out.println("Exa hosted tool protocol checks passed.");
    }
}
