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
import java.util.concurrent.ConcurrentHashMap;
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
    private static final Pattern ENTITY=Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#\\d{1,7}|amp|lt|gt|quot|apos|nbsp|ndash|mdash|times|plusmn);");
    private static final Pattern OMIT=Pattern.compile("(?is)<!--.*?-->|<(script|style|svg|noscript|nav|footer|form|template)\\b[^>]*>.*?(?:</\\1\\s*>|\\z)");
    private static final Pattern TAG=Pattern.compile("(?is)<[^<>]{0,4096}>");
    private static final Pattern BLOCK=Pattern.compile("(?i)</?(?:p|div|br|hr|li|h[1-6]|section|article|dl|dt|dd|tbody|thead|table|tr)\\b[^<>]*>");
    private static final Pattern TITLE=Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern DDG=Pattern.compile("(?is)<a\\b[^>]*class=['\"](?:result-link|result__a)['\"][^>]*>(.*?)</a>");
    private static final Pattern HREF=Pattern.compile("(?i)\\bhref=['\"]([^'\"]+)");
    private static final Pattern SO=Pattern.compile("(?is)data-pcurl=['\"]([^'\"]+)['\"][^>]*>.{0,3000}?<h3\\b[^>]*>(.*?)</h3>");
    private static final Pattern BING=Pattern.compile("(?is)<a\\b[^>]*href=['\"](https://[^'\"]+)['\"][^>]*>\\s*<h2[^>]*>(.*?)</h2>");
    private static final Pattern YAHOO=Pattern.compile("(?is)<a href=\"(https://[^\"]+)\" class=\"sw-Card__space\".{0,20000}?<h3[^>]*>(.*?)</h3>");
    private static final Pattern BAIDU=Pattern.compile("(?is)\"mu\":\"(https://[^\"]+)\".{0,7000}?<h3[^>]*>(.*?)</h3>");
    private static final Pattern SNIPPET=Pattern.compile("(?is)<(?:td|a|p)\\b[^>]*class=['\"][^'\"]*(?:result-snippet|result__snippet|summary|b_lineclamp)[^'\"]*['\"][^>]*>(.*?)</(?:td|a|p)>");
    private static final Pattern ABSTRACT=Pattern.compile("(?is)<span class=\"[^\"]*summary-text_[^\"]*\">(.*?)</span>");
    private final Set<HttpURLConnection> active=Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean cancelled;

    public void cancel(){
        cancelled=true;
        if(active.isEmpty())return;
        Thread close=new Thread(()->{for(HttpURLConnection c:active)c.disconnect();},"web-cancel");
        close.setDaemon(true);
        close.start();
    }

    private boolean stopped(){return cancelled||Thread.currentThread().isInterrupted();}
    private static String clip(String s,int max){return s.length()<=max?s:s.substring(0,max)+"…";}
    private static String decode(String s){
        try{return URLDecoder.decode(s,"UTF-8");}catch(Exception bad){return "";}
    }
    private static boolean sensitive(String value){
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
    private Page fetch(String url,long until)throws Exception{
        for(int redirects=0;redirects<=3&&!stopped();redirects++){
            if(!publicUrl(url))throw new IOException();
            URI u=new URI(url);
            for(InetAddress ip:InetAddress.getAllByName(u.getHost()))if(!publicAddress(ip))throw new IOException();
            int ms=(int)TimeUnit.NANOSECONDS.toMillis(until-System.nanoTime());
            if(ms<=0||stopped())throw new IOException();
            HttpURLConnection conn=(HttpURLConnection)u.toURL().openConnection();
            active.add(conn);
            try{
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setConnectTimeout(Math.min(ms,3800));
                conn.setReadTimeout(Math.min(ms,4500));
                conn.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36 JIngy/1.0");
                conn.setRequestProperty("Accept","text/html,application/xhtml+xml,text/plain");
                conn.setRequestProperty("Accept-Language","en-US,en;q=0.9,zh-CN;q=0.7");
                if(stopped())throw new IOException();
                int code=conn.getResponseCode();
                if(code==301||code==302||code==303||code==307||code==308){
                    url=u.resolve(conn.getHeaderField("Location")).toASCIIString();
                    continue;
                }
                String type=String.valueOf(conn.getContentType()).toLowerCase(Locale.ROOT);
                if(code!=200||!(type.startsWith("text/html")||type.startsWith("application/xhtml+xml")||type.startsWith("text/plain")))throw new IOException();
                try(InputStream in=conn.getInputStream()){
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    byte[] buf=new byte[8192];
                    while(bytes.size()<1500000&&!stopped()&&System.nanoTime()<until){
                        int count=in.read(buf);
                        if(count<0)break;
                        bytes.write(buf,0,count);
                    }
                    if(stopped()||bytes.size()==0)throw new IOException();
                    byte[] data=bytes.toByteArray();
                    Matcher encoding=CHARSET.matcher(type+" "+new String(data,0,Math.min(4096,data.length),StandardCharsets.ISO_8859_1));
                    Charset charset=StandardCharsets.UTF_8;
                    if(encoding.find())try{charset=Charset.forName(encoding.group(1));}catch(IllegalArgumentException ignored){}
                    return new Page(url,new String(data,charset));
                }
            }finally{active.remove(conn);conn.disconnect();}
        }
        throw new IOException();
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
        String text=item.toLowerCase(Locale.ROOT);
        Matcher words=Pattern.compile("[a-z0-9]{2,}|[\\u3040-\\u30ff\\u3400-\\u9fff]+")
            .matcher(query.toLowerCase(Locale.ROOT).replaceAll("site:\\S+",""));
        int count=0,found=0;
        while(words.find()){
            String term=words.group();
            if(term.matches("of|the|and|in|by|on|to|for|or|how|as|is|at|are"))continue;
            if(term.charAt(0)<128||term.length()<3){
                count++;
                if(text.contains(term))found++;
            }else for(int i=0;i+1<term.length();i++){
                count++;
                if(text.contains(term.substring(i,i+2)))found++;
            }
        }
        return found>=Math.max(1,Math.min(3,(count+1)/2))?found:0;
    }

    private static String results(String html,Pattern pattern,String query){
        Map<String,String> links=new LinkedHashMap<>();
        Map<String,Integer> scores=new LinkedHashMap<>();
        Matcher m=pattern.matcher(html);
        while(links.size()<18&&m.find()){
            String url,title;
            if(pattern==DDG){
                Matcher href=HREF.matcher(m.group());
                if(!href.find())continue;
                url=plain(href.group(1));title=plain(m.group(1));
                int p=url.indexOf("uddg=");
                if(p>=0)url=decode(url.substring(p+5).split("&",2)[0]);
            }else{url=plain(m.group(1));title=plain(m.group(2));}
            if(!publicUrl(url)||title.isEmpty()||links.containsKey(url))continue;
            URI source=URI.create(url);
            Matcher site=SITE.matcher(query);
            if(site.find()&&!source.getHost().equalsIgnoreCase(site.group(1))
                    &&!source.getHost().toLowerCase(Locale.ROOT).endsWith("."+site.group(1).toLowerCase(Locale.ROOT)))continue;
            Matcher snip=(pattern==BAIDU?ABSTRACT:SNIPPET).matcher(html)
                    .region(m.end(),Math.min(html.length(),m.end()+(pattern==BAIDU?5800:1300)));
            String content=snip.find()?clip(plain(snip.group(1)),220):"";
            int score=relevance(query,title+" "+source.getHost()+source.getPath()+" "+content);
            if(score>0){
                scores.put(url,score);
                links.put(url,clip(title,140)+"\n"+url+"\n"+content);
            }
        }
        ArrayList<String> keys=new ArrayList<>(links.keySet());
        keys.sort((a,b)->scores.get(b)-scores.get(a));
        ArrayList<String> picks=new ArrayList<>();
        for(String key:keys)if(picks.size()<7)picks.add(links.get(key));
        return clip(String.join("\n\n",picks),4800);
    }
    private enum Engine {
        CN("https://m.so.com/s?q=",SO),
        CN_ALT("https://www.baidu.com/s?wd=",BAIDU),
        EN("https://www.bing.com/search?setlang=en-us&cc=us&adlt=strict&q=",BING),
        JP("https://search.yahoo.co.jp/search?safe=on&p=",YAHOO),
        LITE("https://lite.duckduckgo.com/lite/?q=",DDG);
        final String endpoint;
        final Pattern results;
        Engine(String endpoint,Pattern results){this.endpoint=endpoint;this.results=results;}
    }
    public String search(String query){
        if(query==null||query.trim().isEmpty()||query.length()>240||sensitive(query)||query.contains("://"))
            return "请使用简短的公开关键词，去掉私人信息。";
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        boolean jp=query.matches(".*[\\u3040-\\u30ff].*");
        boolean zh=!jp&&query.matches(".*[\\u3400-\\u9fff].*");
        Engine[] engines=zh?new Engine[]{Engine.CN,Engine.CN_ALT,Engine.JP}
            :new Engine[]{jp?Engine.JP:Engine.EN,jp?Engine.EN:Engine.JP,Engine.LITE};
        for(Engine engine:engines){
            if(stopped()||System.nanoTime()>=until)break;
            try{
                Page page=fetch(engine.endpoint+URLEncoder.encode(query.trim(),"UTF-8"),until);
                String hits=results(page.html,engine.results,query);
                if(!stopped()&&!hits.isEmpty())return "搜索 "+query+" · "+URI.create(engine.endpoint).getHost()+"\n"+hits;
            }catch(Exception ignored){}
        }
        return stopped()?"取消":"未获得可用搜索结果，可换原文关键词或直接读公开页面。";
    }
    static String extract(String html,String find){
        Matcher title=TITLE.matcher(html);
        String label=title.find()?clip(plain(title.group(1)),200):"";
        String content=OMIT.matcher(html).replaceAll(" ").replaceAll("[\\r\\n\\t ]+"," ");
        // Preserve column headings at every excerpt boundary. A row's number alone
        // cannot distinguish e.g. a cost from a percentage on a different page.
        content=content.replaceAll("(?i)<table\\b[^>]*>","\n#table\n")
                .replaceAll("(?i)</table\\s*>","\n#table\n")
                .replaceAll("(?i)<th\\b[^>]*>"," #th ")
                .replaceAll("(?i)</t[hd]\\s*>"," | ");
        content=BLOCK.matcher(content).replaceAll("\n");
        StringBuilder body=new StringBuilder();
        String header="";
        for(String block:content.split("\n")){
            if(block.equals("#table")){header="";continue;}
            String line=plain(block).replaceFirst(" \\|$","").trim();
            if(line.isEmpty())continue;
            if(line.contains("#th ")){
                line=line.replace("#th ","").replaceAll("\\s+"," ");
                if(line.contains(" | "))header=line;
            }
            if(!header.isEmpty()&&line.contains(" | ")&&!line.equals(header))body.append('[').append(header).append("] ");
            body.append(line).append('\n');
            if(body.length()>1500000)break;
        }
        String text=body.toString().trim();
        if(text.isEmpty())return "未读到正文。";
        int cap=5000;
        String key=find==null?"":clip(find.trim(),160).toLowerCase(Locale.ROOT);
        String lower=text.toLowerCase(Locale.ROOT);
        int at=key.isEmpty()?0:lower.indexOf(key);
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
        return label+"\n"+(from>0?"…\n":"")+clip(text.substring(from),cap);
    }

    public String read(String url,String find){
        if(stopped())return "取消";
        try{
            Page page=fetch(url,System.nanoTime()+TimeUnit.SECONDS.toNanos(10));
            String body=extract(page.html,find);
            if(!stopped())return page.url+"\n"+body;
        }catch(Exception ignored){}
        return stopped()?"取消":"未能读取该网页，请用公开 HTTPS 文章地址或换一个来源。";
    }
}
