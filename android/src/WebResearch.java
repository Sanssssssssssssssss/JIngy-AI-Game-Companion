package cn.xiaojing.duo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Per-turn public web tools. No player state, provider credentials or game-specific routing. */
public final class WebResearch {
    private static final Pattern SECRET=Pattern.compile("(?i)(?:\\bbearer\\s+|\\b(?:api[ _-]?key|authorization|sessionid)\\b"
        +"|(?:uid|账号|验证码|手机号码?)\\s*[:=-]?\\s*\\d{4,}"
        +"|(?:^|[^a-z0-9])(?:token|key|auth|sig|signature|session|credential|secret|code|passwd|cookie|password)[\"']?\\s*[:=]"
        +"|(?:sk-|rc-|user_)[a-z\\d_-]{15,}|[\\w.+-]+@[\\w.-]+\\.\\w+|[\\r\\n\\x00])");
    private static final Pattern SITE=Pattern.compile("(?i)(?:^|\\s)site:([a-z0-9.-]+)");
    private static final Pattern CHARSET=Pattern.compile("(?i)charset\\s*=\\s*['\"]?([\\w.-]+)");
    private static final Pattern LANGUAGE=Pattern.compile("(?i)<html\\b[^<>]*?\\blang\\s*=\\s*['\"]?(ja|zh)(?:[-_]([\\w-]+))?\\b");
    private static final Pattern TERM=Pattern.compile("[a-z0-9]{2,}|[\\u3040-\\u30ff\\u3400-\\u9fff]+");
    private static final Pattern ENTITY=Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#\\d{1,7}|amp|lt|gt|quot|apos|nbsp|ndash|mdash|times|plusmn);");
    private static final Pattern OMIT=Pattern.compile("(?is)<!--.*?-->|<(script|style|svg|noscript|nav|footer|form|template)\\b[^>]*>.*?(?:</\\1\\s*>|\\z)");
    private static final Pattern TAG=Pattern.compile("(?is)<[^<>]{0,4096}>");
    private static final Pattern BLOCK=Pattern.compile("(?i)</?(p|div|br|hr|li|h[1-6]|section|article|dl|dt|dd|tbody|thead|table|tr|th|td)\\b[^<>]*>");
    private static final Pattern TITLE=Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern DDG=Pattern.compile("(?is)<a\\b[^>]*class=['\"](?:result-link|result__a)['\"][^>]*>(.*?)</a>");
    private static final Pattern HREF=Pattern.compile("(?i)\\bhref=['\"]([^'\"]+)");
    private static final Pattern ANCHOR=Pattern.compile("(?is)<a\\s+([^<>]{1,2048})>(.{0,512}?)</a\\s*>");
    private static final Pattern SO=Pattern.compile("(?is)data-pcurl=['\"]([^'\"]+)['\"][^>]*>.{0,3000}?<h3\\b[^>]*>(.*?)</h3>");
    private static final Pattern BING=Pattern.compile("(?is)<a\\b[^>]*href=['\"](https://[^'\"]+)['\"][^>]*>\\s*<h2[^>]*>(.*?)</h2>");
    private static final Pattern YAHOO=Pattern.compile("(?is)<a href=\"(https://[^\"]+)\" class=\"sw-Card__space\"[^>]*>(.{0,20000}?)</a>");
    private static final Pattern HEADING=Pattern.compile("(?is)<h3\\b[^>]*>(.*?)</h3>");
    private static final Pattern BAIDU=Pattern.compile("(?is)\"mu\":\"(https://[^\"]+)\".{0,7000}?<h3[^>]*>(.*?)</h3>");
    private static final Pattern SNIPPET=Pattern.compile("(?is)<(?:td|a|p)\\b[^>]*class=['\"][^'\"]*(?:result-snippet|result__snippet|summary|b_lineclamp)[^'\"]*['\"][^>]*>(.*?)</(?:td|a|p)>");
    private static final Pattern ABSTRACT=Pattern.compile("(?is)<span class=\"[^\"]*summary-text_[^\"]*\">(.*?)</span>");
    private final Set<HttpURLConnection> active=Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean cancelled;
    // AIRI serializes tool effects per turn. A socket can outlive cancellation;
    // allow two abandoned reads and one live request, never queue old lookups.
    private static final ThreadPoolExecutor IO=new ThreadPoolExecutor(0,3,10,TimeUnit.SECONDS,
        new SynchronousQueue<>(),r->{
            Thread t=new Thread(r,"whale-web");
            t.setDaemon(true);
            return t;
        });
    private volatile FutureTask<String> pending;

    /** One receipt per attempted engine or page. No queries, paths or exception messages. */
    interface Trace {
        void attempt(String op,String engine,String host,long ms,int count,String status,int http,Map<String,Integer> stages);
    }
    private final Trace trace;
    public WebResearch(){this(null);}
    WebResearch(Trace trace){this.trace=trace;}

    // Only candidates actually inspected, before the output count and size caps.
    static final class Stages {
        int parsed,publicUrls,site,relevant;
        Map<String,Integer> counts(){
            Map<String,Integer> values=new LinkedHashMap<>();
            values.put("parsed",parsed);
            values.put("public",publicUrls);
            values.put("site",site);
            values.put("relevant",relevant);
            return values;
        }
    }

    private final class Attempt {
        final long start=System.nanoTime();
        final Engine engine;
        String host="",status="io";
        int http,count;
        long ms;
        Stages stages;
        Attempt(Engine engine){this.engine=engine;}
        void failure(Exception e){
            if(e instanceof java.net.SocketTimeoutException)status="timeout";
            else if(e instanceof java.net.UnknownHostException)status="dns";
            else if(e instanceof javax.net.ssl.SSLException)status="tls";
        }
        void finish(){
            ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            if(trace==null)return;
            try{
                trace.attempt(engine==null?"read":"search",engine==null?"PAGE":engine.name(),host,
                    ms,count,stopped()?"cancelled":status,http,stages==null?null:stages.counts());
            }catch(RuntimeException ignored){} // A diagnostic sink must not break a turn.
        }
        String note(){
            return failureNote(engine==null?"PAGE":engine.name(),host,ms,status,http);
        }
    }

    String runTool(Callable<String> action)throws Exception{
        FutureTask<String> task=new FutureTask<>(action);
        pending=task;
        try{
            if(stopped())throw new java.io.InterruptedIOException();
            IO.execute(task);
            return task.get();
        }catch(RejectedExecutionException busy){
            return "请求未发出，之前的连接还在关闭。";
        }finally{
            pending=null;
            task.cancel(true);
        }
    }

    public synchronized void cancel(){
        if(cancelled)return;
        cancelled=true;
        FutureTask<String> task=pending;
        if(task!=null)task.cancel(true);
        if(active.isEmpty())return;
        Thread close=new Thread(()->{for(HttpURLConnection c:active)c.disconnect();},"web-cancel");
        close.setDaemon(true);
        close.start();
    }

    boolean stopped(){return cancelled||Thread.currentThread().isInterrupted();}
    void attach(HttpURLConnection connection){active.add(connection);}
    void detach(HttpURLConnection connection){active.remove(connection);}
    void remoteAttempt(String op,String source,String host,long ms,int count,String status,int http){
        if(trace!=null)try{trace.attempt(op,source,host,ms,count,status,http,null);}
        catch(RuntimeException ignored){}
    }
    private static String clip(String s,int max){return s.length()<=max?s:s.substring(0,max)+"…";}
    private static String decode(String s){
        try{return URLDecoder.decode(s,"UTF-8");}catch(Exception bad){return "";}
    }
    static boolean sensitive(String value){
        value=Normalizer.normalize(value,Normalizer.Form.NFKC);
        for(int pass=0;pass<=2;pass++){
            if(SECRET.matcher(value).find())return true;
            if(value.indexOf('%')<0&&value.indexOf('+')<0)break;
            String decoded=decode(value);
            if(decoded.isEmpty()||decoded.equals(value))break;
            value=decoded;
        }
        return false;
    }
    static boolean publicAddress(InetAddress ip){
        if(ip.isAnyLocalAddress()||ip.isLoopbackAddress()||ip.isLinkLocalAddress()
                ||ip.isSiteLocalAddress()||ip.isMulticastAddress())return false;
        byte[] b=ip.getAddress();
        int a=b[0]&255,d=b[1]&255,c=b[2]&255;
        if(b.length==16)return (a&224)==32&&!(a==32&&(d==2||d==1&&(c==0||c==13&&(b[3]&255)==184)));
        return a!=0&&a<224&&!(a==100&&d>=64&&d<128)&&!(a==192&&(d==0||d==88&&c==99))
                &&!(a==198&&(d==18||d==19||d==51&&c==100))&&!(a==203&&d==0&&c==113);
    }

    static boolean publicUrl(String url){
        if(url==null||url.length()>2000||sensitive(url))return false;
        try{
            URI u=new URI(url);
            String host=u.getHost();
            return "https".equalsIgnoreCase(u.getScheme())&&u.getUserInfo()==null
                &&(u.getPort()==-1||u.getPort()==443)&&host!=null&&host.matches("(?i)[a-z0-9.-]+\\.[a-z]{2,63}")
                &&!host.matches("(?i).*\\.(?:localhost|local|internal|lan|home|invalid|test|onion)");
        }catch(Exception e){return false;}
    }

    private static final class Page {
        final String url,html;
        Page(String url,String html){this.url=url;this.html=html;}
    }
    String publicJson(String url)throws IOException{
        Attempt a=new Attempt(null);
        try{
            return fetch(url,System.nanoTime()+TimeUnit.SECONDS.toNanos(10),a,true).html;
        }catch(java.net.SocketTimeoutException timeout){throw timeout;}
        catch(Exception e){throw new IOException(a.http>0&&a.http!=200?Integer.toString(a.http):"");}
    }
    private Page fetch(String url,long until,Attempt a)throws Exception{
        return fetch(url,until,a,false);
    }
    private Page fetch(String url,long until,Attempt a,boolean json)throws Exception{
        for(int redirects=0;redirects<=3&&!stopped();redirects++){
            if(!publicUrl(url)){
                // For a disallowed redirect, retain the last public server's
                // host and 3xx code without exposing its Location header.
                a.status=redirects==0?"blocked":"blocked_redirect";
                throw new IOException();
            }
            URI u=new URI(url);
            a.host=a.engine!=null&&redirects==0?a.engine.host:"";a.http=0;
            a.status="address";
            for(InetAddress ip:InetAddress.getAllByName(u.getHost()))if(!publicAddress(ip))throw new IOException();
            a.host=u.getHost();
            int ms=(int)TimeUnit.NANOSECONDS.toMillis(until-System.nanoTime());
            if(ms<=0||stopped())throw new java.net.SocketTimeoutException();
            a.status="io";
            HttpURLConnection conn=(HttpURLConnection)u.toURL().openConnection();
            active.add(conn);
            try{
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setConnectTimeout(Math.min(ms,3800));
                conn.setReadTimeout(Math.min(ms,4500));
                conn.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36 JIngy/1.0");
                conn.setRequestProperty("Accept",json?"application/json":"text/html,application/xhtml+xml,text/plain");
                conn.setRequestProperty("Accept-Language","en-US,en;q=0.9,zh-CN;q=0.7");
                if(stopped())throw new IOException();
                int code=conn.getResponseCode();
                a.http=Math.max(0,code);
                if(code==301||code==302||code==303||code==307||code==308){
                    a.status="redirect";
                    if(json)throw new IOException();
                    url=u.resolve(conn.getHeaderField("Location")).toASCIIString();
                    continue;
                }
                String type=String.valueOf(conn.getContentType()).toLowerCase(Locale.ROOT);
                if(code!=200){a.status="http";throw new IOException();}
                if(json?!type.startsWith("application/json"):
                        !(type.startsWith("text/html")||type.startsWith("application/xhtml+xml")||type.startsWith("text/plain"))){
                    a.status=type.startsWith("application/pdf")?"pdf":"unsupported";
                    throw new IOException();
                }
                try(InputStream in=conn.getInputStream()){
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    byte[] buf=new byte[8192];
                    while(bytes.size()<1500000&&!stopped()&&System.nanoTime()<until){
                        int count=in.read(buf);
                        if(count<0)break;
                        bytes.write(buf,0,count);
                    }
                    if(stopped()||bytes.size()==0){
                        a.status=System.nanoTime()>=until?"timeout":"empty";
                        throw new IOException();
                    }
                    a.status="parse";
                    return new Page(url,json?bytes.toString("UTF-8"):decodePage(type,bytes.toByteArray()));
                }
            }finally{active.remove(conn);conn.disconnect();}
        }
        throw new IOException();
    }

    static String decodePage(String type,byte[] data){
        String head=new String(data,0,Math.min(4096,data.length),StandardCharsets.ISO_8859_1);
        Matcher encoding=CHARSET.matcher(type+" "+head);
        if(encoding.find())try{return new String(data,Charset.forName(encoding.group(1)));}catch(IllegalArgumentException ignored){}
        String text=new String(data,StandardCharsets.UTF_8);
        // Some older guides carry only a language declaration. Don't reinterpret
        // valid UTF-8 or a single broken character at a download boundary.
        Matcher lang=LANGUAGE.matcher(head);
        if(text.indexOf('\ufffd')!=text.lastIndexOf('\ufffd')&&lang.find()){
            String name=lang.group(1).equalsIgnoreCase("ja")?"windows-31j"
                :String.valueOf(lang.group(2)).matches("(?i)tw|hk|hant.*")?"Big5":"GB18030";
            try{
                String alt=new String(data,Charset.forName(name));
                if(alt.indexOf('\ufffd')==alt.lastIndexOf('\ufffd'))return alt;
            }catch(IllegalArgumentException ignored){}
        }
        return text;
    }

    private static String plain(String text){
        Matcher m=ENTITY.matcher(TAG.matcher(text).replaceAll(""));
        StringBuffer out=new StringBuffer();
        while(m.find()){
            String entity=m.group(1),value;
            switch(entity){
                case "amp":value="&";break;
                case "lt":value="<";break;
                case "gt":value=">";break;
                case "apos":value="'";break;
                case "quot":value="\"";break;
                case "ndash":value="–";break;
                case "mdash":value="—";break;
                case "times":value="×";break;
                case "plusmn":value="±";break;
                case "nbsp":value=" ";break;
                default:
                    int cp=entity.startsWith("#x")?Integer.parseInt(entity.substring(2),16):Integer.parseInt(entity.substring(1));
                    value=Character.isValidCodePoint(cp)?new String(Character.toChars(cp)):" ";
            }
            m.appendReplacement(out,Matcher.quoteReplacement(value));
        }
        return m.appendTail(out).toString().replaceAll("\\s+"," ").trim();
    }

    // Some providers return an unrelated default feed when nothing matches.
    // Require lexical overlap with the actual query rather than trusting rank.
    static int relevance(String query,String item){
        String text=Normalizer.normalize(item,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Matcher words=TERM.matcher(Normalizer.normalize(query,Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replaceAll("site:\\S+",""));
        int count=0,found=0,bonus=0,latin=0,matchedLatin=0;
        while(words.find()){
            String term=words.group();
            if(term.matches("of|the|and|in|by|on|to|for|or|how|as|is|at|are"))continue;
            if(term.charAt(0)<128){
                // Version identifiers are high-information tokens. Require a
                // whole word so that a longer, different edition can't match.
                boolean word=term.matches(".*[a-z].*");
                if(word)latin++;
                count++;
                if(Pattern.compile("(?<![a-z0-9])"+term+"(?![a-z0-9])").matcher(text).find()){
                    found++;
                    if(word)matchedLatin++;
                    if(word&&term.matches(".*[0-9].*"))bonus+=4;
                }
            }else if(term.length()<3){
                count++;
                if(text.contains(term))found++;
            }else for(int i=0;i+1<term.length();i++){
                count++;
                if(text.contains(term.substring(i,i+2)))found++;
            }
        }
        // A page matching only the translated tail of a mixed query should
        // not stop the search at an unrelated news feed.
        if(latin>=2&&matchedLatin==0)return 0;
        return found>=Math.max(1,Math.min(3,(count+1)/2))?found+bonus:0;
    }

    static String results(String html,Engine engine,String query){
        return String.join("\n\n",cards(html,engine,query,null));
    }
    static ArrayList<String> cards(String html,Engine engine,String query,Stages stages){
        Map<String,String> links=new LinkedHashMap<>();
        Map<String,Integer> scores=new LinkedHashMap<>();
        Pattern pattern=engine.results;
        Matcher m=pattern.matcher(html);
        while(links.size()<18&&m.find()){
            if(stages!=null)stages.parsed++;
            String url,title;
            int start=m.end(),end=Math.min(html.length(),start+(pattern==BAIDU?5800:1300));
            if(pattern==DDG){
                Matcher href=HREF.matcher(m.group());
                if(!href.find())continue;
                url=plain(href.group(1));title=plain(m.group(1));
                int p=url.indexOf("uddg=");
                if(p>=0)url=decode(url.substring(p+5).split("&",2)[0]);
            }else if(pattern==YAHOO){
                // A video tile without an h3 must not borrow the next link's title or summary.
                Matcher heading=HEADING.matcher(html).region(m.start(2),m.end(2));
                if(!heading.find())continue;
                url=plain(m.group(1));title=plain(heading.group(1));
                start=heading.end();end=m.end(2);
            }else{url=plain(m.group(1));title=plain(m.group(2));}
            if(pattern!=YAHOO){
                Matcher next=pattern.matcher(html).region(start,end);
                if(next.find())end=next.start();
            }
            if(!publicUrl(url)||title.isEmpty()||links.containsKey(url))continue;
            URI source=URI.create(url);
            if(source.getHost().equalsIgnoreCase(engine.host))continue;
            if(stages!=null)stages.publicUrls++;
            Matcher site=SITE.matcher(query);
            if(site.find()&&!source.getHost().equalsIgnoreCase(site.group(1))
                    &&!source.getHost().toLowerCase(Locale.ROOT).endsWith("."+site.group(1).toLowerCase(Locale.ROOT)))continue;
            if(stages!=null)stages.site++;
            Matcher snip=(pattern==BAIDU?ABSTRACT:SNIPPET).matcher(html).region(start,end);
            String content=snip.find()?clip(plain(snip.group(1)),440):"";
            int score=relevance(query,title+" "+source.getHost()+source.getPath()+" "+content);
            if(score>0){
                // Engines splice distant phrases around ellipses. Keep this
                // label out of the matching text and the source quotation.
                if(content.contains("...")||content.contains("…"))content="【有省略】"+content;
                scores.put(url,score);
                links.put(url,clip(title,140)+"\n"+url+"\n"+content);
            }
        }
        if(stages!=null)stages.relevant=links.size();
        ArrayList<String> keys=new ArrayList<>(links.keySet());
        keys.sort((a,b)->scores.get(b)-scores.get(a));
        ArrayList<String> picks=new ArrayList<>();
        int left=4800;
        for(String key:keys){
            if(picks.size()>=7)break;
            String card=links.get(key);
            if(card.length()>left)continue; // Never cut a URL or splice its snippet.
            picks.add(card);
            left-=card.length()+2;
        }
        return picks;
    }
    enum Engine {
        CN("https://m.so.com/s?q=",SO),
        CN_ALT("https://www.baidu.com/s?wd=",BAIDU),
        EN("https://www.bing.com/search?setlang=en-us&cc=us&adlt=strict&q=",BING),
        JP("https://search.yahoo.co.jp/search?safe=on&p=",YAHOO),
        LITE("https://lite.duckduckgo.com/lite/?q=",DDG);
        final String endpoint,host;
        final Pattern results;
        Engine(String endpoint,Pattern results){this.endpoint=endpoint;this.host=URI.create(endpoint).getHost();this.results=results;}
    }
    public String search(String query){return search(query,"auto");}
    public String search(String query,String source){
        if(query==null||query.trim().isEmpty()||query.length()>240||sensitive(query)||query.contains("://"))
            return "请使用简短的公开关键词，去掉私人信息。";
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        boolean zh=!query.matches(".*[\\u3040-\\u30ff].*")&&query.matches(".*[\\u3400-\\u9fff].*");
        Engine[] engines=zh?new Engine[]{Engine.CN,Engine.CN_ALT,Engine.JP}
            :new Engine[]{Engine.JP,Engine.EN,Engine.LITE};
        if(source!=null)for(Engine e:Engine.values())
            if(e.name().equalsIgnoreCase(source.trim())||e.host.equalsIgnoreCase(source.trim()))engines=new Engine[]{e};
        ArrayList<String> failures=new ArrayList<>();
        for(Engine engine:engines){
            if(stopped()||System.nanoTime()>=until)break;
            Attempt a=new Attempt(engine);
            try{
                Page page=fetch(engine.endpoint+URLEncoder.encode(query.trim(),"UTF-8"),until,a);
                if(trace!=null)a.stages=new Stages();
                ArrayList<String> hits=cards(page.html,engine,query,a.stages);
                a.count=hits.size();
                a.status=!hits.isEmpty()?"ok":engine.results.matcher(page.html).find()?"filtered":"no_cards";
                // The query stays in the tool call. Repeating a guess in the
                // result would also present it as evidence in the next turn.
                if(!stopped()&&!hits.isEmpty())return "搜索摘要 · "+a.host+"（"+engine.name()+"，省略处需核对正文）\n"+String.join("\n\n",hits);
            }catch(Exception e){a.failure(e);}
            finally{a.finish();}
            failures.add(a.note());
        }
        return stopped()?"取消":"未获得可用搜索结果\n"+String.join("\n",failures);
    }
    // Only observations go back to the caller. Do not echo the request,
    // exception message, response body or a rejected redirect destination.
    static String failureNote(String engine,String host,long ms,String status,int http){
        return engine+(host.isEmpty()?"":" "+host)+(http>0?" · HTTP "+http:"")
            +" · "+ms+" ms · "+reason(status,http);
    }
    private static String reason(String status,int http){
        switch(status){
            case "no_cards":return "未识别到结果条目";
            case "filtered":return "识别到条目，筛选后无可用结果";
            case "service":return "检索服务返回工具错误";
            case "protocol":return "检索服务未返回完整的工具响应";
            case "no_results":return "检索服务没有返回来源";
            case "too_large":return "检索服务响应过大";
            case "address":return "未解析到可用公网地址";
            case "dns":return "域名解析失败";
            case "tls":return "安全连接失败";
            case "timeout":return "超时";
            case "http":
                if(http==429)return "该服务正在限流，未取得内容";
                return http==202?"请求已接受，未取得内容":http==403?"拒绝访问":"未取得内容";
            case "pdf":return "PDF 不能提取正文";
            case "unsupported":return "格式不支持";
            case "blocked":return "只接受公开 HTTPS 地址";
            case "blocked_redirect":return "重定向目标不符合公开 HTTPS 要求";
            case "redirect":return "重定向失败";
            case "parse":case "empty":return "未读到正文";
            default:return "连接失败";
        }
    }
    // HTML cells can occupy slots on later rows. Track their positions without
    // copying text across rows or allocating storage based on page attributes.
    private static final Pattern SPAN=Pattern.compile("(?i)\\s(row|col)span\\s*=\\s*['\"]?(\\d{1,5})\\b");
    private static final class Columns{
        final int[] until=new int[64],start=new int[64],end=new int[64];
        int row,column;
        void cell(int index,String tag){
            if(index==0){row++;column=0;}
            while(column<until.length&&until[column]>=row)column++;
            if(index>=start.length||column>=until.length){column=65;return;}
            int width=1,height=1;
            Matcher span=SPAN.matcher(tag);
            while(span.find()){
                int n=Integer.parseInt(span.group(2));
                if(span.group(1).equalsIgnoreCase("row"))height=n==0?Integer.MAX_VALUE:n;
                else width=Math.max(1,n);
            }
            start[index]=column+1;
            end[index]=column+width;
            while(column<end[index]&&column<until.length){
                until[column++]=height==Integer.MAX_VALUE?height:row+height-1;
            }
            column=end[index];
        }
    }
    private static String numbered(String line,int cells,boolean heading,Columns grid){
        if(grid.column<4||grid.column>64)return line;
        String[] values=line.split("\\s*\\|\\s*",-1);
        if(values.length!=cells)return line;
        // Dense data must remain searchable as adjacent literal cells.
        if(!heading&&grid.column==cells&&!java.util.Arrays.asList(values).contains(""))return line;
        StringBuilder result=new StringBuilder();
        for(int i=0;i<cells;i++)if(!values[i].isEmpty()){
            if(result.length()>0)result.append(" | ");
            result.append('#').append(grid.start[i]);
            if(grid.end[i]!=grid.start[i])result.append('-').append(grid.end[i]);
            result.append('=').append(values[i]);
        }
        return result.toString();
    }
    private static String bodyText(String html){
        String content=OMIT.matcher(html).replaceAll(" ").replaceAll("[\\r\\n\\t ]+"," ");
        Matcher blocks=BLOCK.matcher(content);
        StringBuilder body=new StringBuilder(),row=new StringBuilder();
        int pos=0,cells=0;
        Columns grid=new Columns();
        boolean firstRow=true;
        boolean inCell=false,hasTh=false,hasTd=false;
        String header="";
        while(body.length()<1500000){
            boolean found=blocks.find();
            row.append(content,pos,found?blocks.start():content.length());
            String tag=found?blocks.group(1).toLowerCase(Locale.ROOT):"";
            if(found)pos=blocks.end();
            if(tag.equals("td")||tag.equals("th")){
                inCell=content.charAt(blocks.start()+1)!='/';
                if(inCell){
                    grid.cell(cells,blocks.group());
                    cells++;
                    hasTh|=tag.equals("th");
                    hasTd|=tag.equals("td");
                }else row.append(" | ");
                continue;
            }
            // Paragraphs and line breaks inside one cell belong to the same row.
            if(found&&inCell&&!tag.equals("tr")&&!tag.equals("table")){
                row.append(' ');
                continue;
            }
            String line=plain(row.toString());
            if(line.endsWith(" |"))line=line.substring(0,line.length()-2);
            if(cells>0){
                line=numbered(line,cells,firstRow||hasTh&&!hasTd,grid);
                firstRow=false;
            }
            if(!line.isEmpty()&&!line.equals("|")){
                // Keep column units at excerpt boundaries. A row header can precede data cells.
                if(hasTh&&!hasTd)header=line.contains(" | ")?line:"";
                else if(hasTd&&!header.isEmpty()&&line.contains(" | "))body.append('[').append(header).append("] ");
                body.append(line).append('\n');
            }
            if(!found)break;
            if(tag.equals("table")){header="";firstRow=true;}
            if(tag.equals("table")||tag.equals("tbody")||tag.equals("thead"))grid=new Columns();
            row.setLength(0);
            cells=0;
            inCell=hasTh=hasTd=false;
        }
        return body.toString().trim();
    }
    // Keep one UTF-16 unit per unit so search offsets still index the original
    // page. Full case folding or NFKC may change the length of the text.
    private static String folded(String value){
        char[] chars=value.toCharArray();
        for(int i=0;i<chars.length;i++){
            char c=chars[i];
            if(c>='\uff01'&&c<='\uff5e')c-=0xfee0;
            chars[i]=Character.isSpaceChar(c)?' ':Character.toLowerCase(c);
        }
        return new String(chars);
    }
    static String extract(String html,String find){
        Matcher title=TITLE.matcher(html);
        String label=title.find()?clip(plain(title.group(1)),200):"";
        String text=bodyText(html);
        if(text.isEmpty())return "未读到正文。";
        int cap=5000;
        String key=find==null?"":folded(clip(find.trim(),160));
        String lower=folded(text);
        int at=key.isEmpty()?0:lower.indexOf(key);
        // Earlier pages may later be reduced to their head and tail. Put a
        // distant exact hit beside its title, including the row's own units.
        String match="";
        if(at<0)match="未找到连续原文，以下是候选片段。\n";
        else if(at>220){
            int start=Math.max(at-120,text.lastIndexOf('\n',at)+1);
            int end=text.indexOf('\n',at+key.length());
            end=Math.min(end<0?text.length():end,at+key.length()+180);
            match="命中行："+text.substring(start,end)+"\n";
            // A short heading may be followed by the dates and rewards on
            // separate lines. Preserve their order when prior pages shrink.
            if(end<text.length()&&end-start<=72&&!match.contains(" | ")){
                int limit=Math.min(text.length(),end+180);
                int next=limit==text.length()?limit:text.lastIndexOf('\n',limit);
                if(next<=end)next=limit;
                match+="紧随原文："+text.substring(end+1,next)+(next==limit&&limit<text.length()?"…":"")+"\n";
            }
        }
        if(at<0){
            int best=-1;
            String[] terms=key.split("[\\s,，|/]+");
            for(int start=0;start<text.length();start+=cap/3){
                String part=lower.substring(start,Math.min(start+cap,lower.length()));
                int score=0;
                for(String term:terms)if(!term.isEmpty()&&part.contains(term))score++;
                if(score>best){best=score;at=start+cap/3;}
            }
        }
        int from=Math.min(Math.max(0,text.length()-cap),Math.max(0,at-cap/3));
        if(from>0){
            int boundary=text.lastIndexOf('\n',from)+1;
            if(boundary+cap<Math.min(text.length(),at+Math.max(200,key.length()))){
                int next=text.indexOf('\n',from);
                if(next>=0&&next<at)from=next+1;
            }else from=boundary;
        }
        return label+"\n"+match+(from>0?"…\n":"")+clip(text.substring(from),cap-match.length());
    }

    // Preserve destinations separately. Inserting URLs into the text breaks
    // exact phrase search and table columns. These links have not been read.
    static String article(String html,String find,String url){
        String body=extract(html,find);
        if(body.equals("未读到正文。"))return body;
        URI base=URI.create(url);
        Matcher anchors=ANCHOR.matcher(OMIT.matcher(html).replaceAll(""));
        Map<String,String> links=new LinkedHashMap<>();
        int room=1800;
        while(room>48&&anchors.find()){
            Matcher attr=HREF.matcher(anchors.group(1));
            if(!attr.find())continue;
            String label=plain(anchors.group(2)).trim();
            if(label.isEmpty()||label.length()>96||!body.contains(label)||sensitive(label))continue;
            String href=plain(attr.group(1)).trim();
            if(href.isEmpty()||href.startsWith("#")||href.contains("?"))continue;
            try{
                URI target=base.resolve(href);
                String link=target.toString();
                int size=link.length()+label.length()+3;
                if(size>room||!base.getHost().equalsIgnoreCase(target.getHost())||!publicUrl(link)
                        ||target.getPath().equals(base.getPath())||links.containsKey(link))continue;
                links.put(link,label);
                room-=size;
            }catch(IllegalArgumentException ignored){ /* malformed href */ }
        }
        if(links.isEmpty())return body;
        StringBuilder out=new StringBuilder(body).append("\n原页内链（未读取）");
        for(Map.Entry<String,String> ref:links.entrySet())
            out.append('\n').append(ref.getValue()).append("  ").append(ref.getKey());
        return out.toString();
    }

    public String read(String url,String find){
        if(stopped())return "取消";
        Attempt a=new Attempt(null);
        try{
            Page page=fetch(url,System.nanoTime()+TimeUnit.SECONDS.toNanos(10),a);
            String body=article(page.html,find,page.url);
            if(body.equals("未读到正文。"))a.status="empty";
            else if(!stopped()){
                a.count=1;
                a.status=body.contains("\n未找到连续原文，")?"candidate":"ok";
                return page.url+"\n"+body;
            }
        }catch(Exception e){a.failure(e);}
        finally{a.finish();}
        return stopped()?"取消":"未能读取该网页\n"+a.note();
    }
}
