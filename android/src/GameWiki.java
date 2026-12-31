package cn.xiaojing.duo;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** MediaWiki Action API as used by https://github.com/mrfentmen/walkthrough-mcp/blob/main/src/api.ts.
 * Read rendered HTML so template fields (item locations, exceptions) survive extraction. */
final class GameWiki {
    private static final String INDEX="strategywiki.org";

    static String request(boolean read,String source,String value)throws IOException{
        String host=INDEX,op;
        boolean chapters="CHAPTERS".equals(source);
        if(!"WIKI".equals(source)&&(!chapters||read))return null;
        if(read){
            if(!WebResearch.publicUrl(value))return null;
            URI page=URI.create(value);
            host=page.getHost();
            String path=page.getPath();
            if(!(INDEX.equalsIgnoreCase(host)||"bg3.wiki".equalsIgnoreCase(host))
                    ||!path.startsWith("/wiki/")||path.length()<=6||page.getRawQuery()!=null)return null;
            op="parse&prop=text&disableeditsection=1&redirects=1&page="+URLEncoder.encode(path.substring(6),"UTF-8");
        }else{
            if(value==null||value.trim().isEmpty()||value.length()>240||value.contains("://")||WebResearch.sensitive(value))return null;
            op=chapters?"query&list=allpages&aplimit=50&apprefix="+URLEncoder.encode(value.trim()+"/","UTF-8")
                :"query&list=search&srlimit=10&srsearch="+URLEncoder.encode(value.trim(),"UTF-8");
        }
        return "https://"+host+"/w/api.php?format=json&action="+op;
    }

    private static String article(String host,String title)throws IOException{
        return "https://"+host+"/wiki/"+URLEncoder.encode(title.replace(' ','_'),"UTF-8").replace("%2F","/");
    }

    static String render(JSONObject data,String host,boolean read,String source,String find)throws JSONException,IOException{
        if(read){
            JSONObject page=data.getJSONObject("parse");
            String title=page.getString("title");
            String url=article(host,title);
            String text=WebResearch.article(page.getJSONObject("text").getString("*"),find,url);
            if(text.equals("未读到正文。"))return "";
            return url+"\n"+title+"\n"+text.trim();
        }
        boolean chapters="CHAPTERS".equals(source);
        JSONArray rows=data.getJSONObject("query").getJSONArray(chapters?"allpages":"search");
        if(rows.length()==0)return "";
        StringBuilder out=new StringBuilder(chapters?"章节目录":"搜索摘要").append(" · StrategyWiki");
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            String title=row.getString("title"),snippet=row.optString("snippet","");
            out.append("\n\n").append(title).append('\n').append(article(host,title));
            if(!snippet.isEmpty())out.append('\n').append(WebResearch.extract(snippet,"").trim());
        }
        if(data.has("continue"))out.append("\n…还有更多条目。");
        return out.toString();
    }

    static String call(WebResearch web,boolean reading,String source,String value,String find){
        long start=System.nanoTime(),ms;
        String host="",status="io";
        int count=0,http=0;
        try{
            if(web.stopped())return "取消";
            String url=request(reading,source,value);
            if(url==null){
                status="blocked";
                return "未发出请求。请使用简短公开标题或 StrategyWiki、bg3.wiki 的 HTTPS /wiki/ 文章地址。";
            }
            host=URI.create(url).getHost();
            String json=web.publicJson(url);
            http=200;
            if(web.stopped())return "取消";
            JSONObject data=new JSONObject(json);
            if(data.has("error"))status="service";
            else{
                String text=render(data,host,reading,source,find);
                if(text.isEmpty())status=reading?"empty":"no_results";
                else{
                    count=reading?1:data.getJSONObject("query").getJSONArray("CHAPTERS".equals(source)?"allpages":"search").length();
                    status=reading&&text.contains("\n未找到连续原文，")?"candidate":"ok";
                    return web.stopped()?"取消":text;
                }
            }
        }catch(java.net.SocketTimeoutException e){status="timeout";}
        catch(JSONException e){status="protocol";}
        catch(IOException e){
            if(e.getMessage()!=null&&e.getMessage().matches("[1-5][0-9]{2}")){http=Integer.parseInt(e.getMessage());status="http";}
        }finally{
            ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            web.remoteAttempt(reading?"read":"search",source,host,ms,count,web.stopped()?"cancelled":status,http);
        }
        return web.stopped()?"取消":(reading?"未能读取该网页":"未获得可用搜索结果")+"\n"
            +WebResearch.failureNote(source,host,ms,status,http);
    }
}
