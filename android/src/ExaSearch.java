package cn.xiaojing.duo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Stateless calls to Exa's hosted MCP tools. No model credentials or conversation envelope. */
final class ExaSearch {
    private static final String HOST="mcp.exa.ai";
    private static final int MAX_BYTES=256*1024, MAX_TEXT=16000;
    static JSONObject request(boolean reading,String value,String objective)throws JSONException{
        if(reading?!WebResearch.publicUrl(value):value.isEmpty()||value.length()>360
                ||value.contains("://")||WebResearch.sensitive(value))return null;
        if(objective.length()>360||objective.contains("://")||WebResearch.sensitive(objective))return null;
        JSONObject args=new JSONObject();
        if(reading){
            args.put("urls",new JSONArray().put(value)).put("maxCharacters",MAX_TEXT);
            if(!objective.isEmpty())args.put("query",objective);
        }else args.put("query",value).put("objective",objective.isEmpty()?value:objective).put("numResults",4);
        JSONObject params=new JSONObject().put("name",reading?"web_fetch_exa":"web_search_exa").put("arguments",args);
        return new JSONObject().put("jsonrpc","2.0").put("id",1).put("method","tools/call").put("params",params);
    }

    // The hosted endpoint returns one JSON-RPC reply, as JSON or an SSE data event.
    static JSONObject response(String body)throws JSONException{
        String data=body.trim();
        if(data.startsWith("{")){
            JSONObject reply=new JSONObject(data);
            if(reply.optInt("id",-1)==1)return reply;
        }
        for(String line:data.split("\n"))if(line.startsWith("data:")){
            JSONObject event=new JSONObject(line.substring(5).trim());
            if(event.optInt("id",-1)==1)return event;
        }
        throw new JSONException("No matching Exa response");
    }

    static String text(JSONObject result)throws JSONException{
        JSONArray parts=result.getJSONArray("content");
        StringBuilder text=new StringBuilder();
        for(int i=0;i<parts.length();i++){
            JSONObject part=parts.getJSONObject(i);
            if("text".equals(part.optString("type")))text.append(part.getString("text")).append('\n');
        }
        return text.toString().trim();
    }

    // Preserve provider diagnostics without turning help links into evidence.
    static String diagnostic(JSONObject reply)throws JSONException{
        JSONObject error=reply.optJSONObject("error");
        String reason=error!=null?error.optString("message"):text(reply.getJSONObject("result"));
        String code=error!=null&&error.has("code")?" RPC "+error.optInt("code"):"";
        String line=reason.split("https?://",2)[0].replaceAll("\\s+"," ").trim();
        if(line.isEmpty()||WebResearch.sensitive(line))return code;
        return code+" · 服务说明（外部）"+line.substring(0,Math.min(180,line.length()));
    }

    static String call(WebResearch web,boolean reading,String value,String objective){
        String status="io",detail="",prefix=reading?"未能读取该网页":"未获得可用搜索结果";
        int http=0,count=0;
        long started=System.nanoTime(),ms;
        HttpURLConnection conn=null;
        try{
            if(web.stopped())return "取消";
            JSONObject req=request(reading,value.trim(),objective.trim());
            if(req==null){status="blocked";return "未发出请求。仅接受公开网页或简短公开检索词，请检查地址和隐私信息。";}
            byte[] json=req.toString().getBytes(StandardCharsets.UTF_8);
            conn=(HttpURLConnection)new URL("https://"+HOST+"/mcp").openConnection();
            web.attach(conn);
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Accept","application/json, text/event-stream");
            conn.setRequestProperty("Content-Type","application/json");
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(json.length);
            if(web.stopped())return "取消";
            try(OutputStream out=conn.getOutputStream()){out.write(json);}
            http=conn.getResponseCode();
            if(http!=200)status="http";
            else try(InputStream in=conn.getInputStream()){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] buf=new byte[8192];
                for(int n;!web.stopped()&&(n=in.read(buf))!=-1;){
                    if(bytes.size()+n>MAX_BYTES){status="too_large";break;}
                    if(System.nanoTime()-started>TimeUnit.SECONDS.toNanos(16))throw new SocketTimeoutException();
                    bytes.write(buf,0,n);
                }
                if(web.stopped())return "取消";
                if(!status.equals("too_large")){
                    JSONObject reply=response(bytes.toString("UTF-8"));
                    JSONObject result=reply.optJSONObject("result");
                    if(reply.has("error")||result!=null&&result.optBoolean("isError")){
                        status="service";
                        detail=diagnostic(reply);
                    }
                    else if(result==null)status="protocol";
                    else{
                        String content=text(result);
                        if(!content.isEmpty()&&(reading||content.contains("https://"))){
                            if(content.length()>MAX_TEXT){
                                int end=Character.isHighSurrogate(content.charAt(MAX_TEXT-1))?MAX_TEXT-1:MAX_TEXT;
                                content=content.substring(0,end)+"\n…摘录未完…";
                            }
                            status="ok";
                            count=reading?1:Math.max(1,content.split("\nURL: https://",-1).length-1);
                            return (reading?value+"\nExa 网页摘录":"搜索摘要 · Exa（网页摘录）")+"\n"+content;
                        }
                        status="no_results";
                    }
                }
            }
        }catch(SocketTimeoutException e){status="timeout";}
        catch(JSONException e){status="protocol";}
        catch(java.io.IOException e){status="io";}
        finally{
            if(conn!=null){web.detach(conn);conn.disconnect();}
            ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
            web.remoteAttempt(reading?"read":"search","EXA",HOST,ms,count,web.stopped()?"cancelled":status,http);
        }
        return web.stopped()?"取消":prefix+"\n"+WebResearch.failureNote("EXA",HOST,ms,status,http)+detail;
    }
}
