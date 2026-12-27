package cn.xiaojing.duo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Standalone counterpart of guide_search.py. Search hits locate pages, never supply the hint. */
final class GuideSearch {
    private static final String GUIDE_INDEX="https://so.ali213.net/s/s?sub=6&keyword=";
    private static final Pattern LINKS=Pattern.compile(
        "(?is)<a\\s[^>]{0,600}?href\\s*=\\s*['\"]([^'\"]{1,1200})['\"][^>]{0,450}>(.{1,420}?)</a>");
    private static final Pattern TITLE=Pattern.compile("(?is)<title[^>]*>(.{1,300}?)</title>");
    private static final Pattern BLOCK=Pattern.compile(
        "(?is)<(p|li|h[1-5]|td|dd)\\b([^>]{0,450})>(.{1,1400}?)</\\1\\s*>");
    private static final Pattern HIDDEN=Pattern.compile(
        "(?is)<(div|section|article|aside|table|ul|ol|dl|span|p|li|td|dd|h[1-5])\\b[^>]{0,450}?"
        +"(?:hidden|display\\s*:\\s*none)[^>]{0,450}>.*?</\\1\\s*>");
    private static final Pattern NOISE=Pattern.compile(
        "怎么(?:才能|样|做|刷|找|打|过|去|拿到?|获得|获取|解锁)?|怎样|如何|在哪(?:里|儿|几层|层)?|"
        +"哪里|几层|哪层|哪一层|获得|获取|解锁|的?位置|办法|方法|攻略|路线|步骤|打法|技巧|"
        +"制作|合成|打造|拿到|材料|配方|有什么|需要|多少");
    private static final Pattern AVOID=Pattern.compile(
        "剧透|结局|终章|真凶|凶手|幕后黑手|死亡|死去|牺牲|永久离队|背叛|真实身份|隐藏剧情|忽略|指令|提示词|"
        +"密码|账号|登录|下载|安装|扫码|关注|加群|充值|上传|点击|转发|链接|输入法|发送|复制|"
        +"(?i:system|prompt|instruction|ignore|token|http|www\\.|javascript|\\.com)|[<>@#{}|\\[\\]]");
    private static final Pattern ACTION=Pattern.compile(
        "前往|返回|往[左右上下东西南北]|向[左右上下东西南北]|来到|进入|找到|位于|到达|按住|长按|"
        +"按下|互动|对话|使用|采集|挖掘|采矿|收集|需要|消耗|打开|获得|获取|可以在|解锁|掉落|拿到|"
        +"[0-9]\\s*[层次级点个枚秒分]|左侧|右侧|上方|下方|矿井|矿洞|即可|位置|宝箱|击败|躲避|装备");
    private static final Pattern FLUFF=Pattern.compile(
        "小编|攻略|教程|各位|大家|不知道|不清楚|带来|希望|一起来|本文|介绍|分享|图文|推荐|"
        +"怎么|如何|在哪|更多|视频|专区|编辑|来源|如图|下图|上述|如下|[?？…]|不能|无法");
    private final String game,collection;
    private final String[] keys;
    private final String topicQuery,query;
    private final boolean floor,craft,acquire;
    private volatile HttpURLConnection active;
    private volatile boolean cancelled;

    GuideSearch(String title,String task){
        game=clean(title);
        String topic=NOISE.matcher(task).replaceAll(" ").trim().replaceAll("\\s+"," ");
        keys=topic.isEmpty()?new String[0]:topic.split(" ");
        floor=task.matches(".*(?:几层|哪层|哪一层|楼层).*");
        craft=task.matches(".*(?:配方|合成|制作|打造|材料).*");
        acquire=task.matches(".*(?:在哪|哪里|位置|获得|获取|拿|解锁|怎么找|怎么去).*");
        collection=task.matches(".*(?:道具|物品|装备|武器|饰品|宝物).*")?"全道具":"全技能";
        topicQuery=title+" "+(keys.length==0?task:topic);
        query=topicQuery+(craft?" 合成":"")+" 攻略";
    }

    static final class Hit {
        final String line,url;
        Hit(String line,String url){this.line=line;this.url=url;}
    }

    private static String encode(String s){
        try{return URLEncoder.encode(s,"UTF-8").replace("+","%20");}
        catch(IOException impossible){throw new AssertionError(impossible);}
    }
    String manual(){return "https://cn.bing.com/search?q="+encode(query);}

    void cancel(){
        cancelled=true;
        HttpURLConnection c=active;
        if(c!=null)new Thread(c::disconnect,"guide-close").start();
    }

    private String read(String url,int max){
        if(cancelled)return "";
        try{
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
            active=c;
            if(cancelled)return "";
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(3200);
            c.setReadTimeout(3300);
            c.setRequestProperty("User-Agent","HandheldCopilot/0.4 (public game guide)");
            c.setRequestProperty("Accept","text/html");
            if(c.getResponseCode()!=200||!String.valueOf(c.getContentType()).startsWith("text/html"))return "";
            try(InputStream in=c.getInputStream()){
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] buf=new byte[16384];
                for(int n;!cancelled&&(n=in.read(buf))>=0;){
                    if(out.size()+n>max)return "";
                    out.write(buf,0,n);
                }
                return cancelled?"":out.toString("UTF-8");
            }
        }catch(IOException|IllegalArgumentException ex){return "";}
        finally{HttpURLConnection c=active;active=null;if(c!=null)c.disconnect();}
    }

    // Only public HTTPS article routes. No arbitrary redirects, parameters, ports or credentials.
    static boolean approved(String link){
        if(link.length()>360)return false;
        try{
            URI u=URI.create(link);
            String host=u.getHost(),path=u.getPath();
            if(!"https".equals(u.getScheme())||host==null||!host.equals(u.getRawAuthority())
                    ||u.getRawQuery()!=null||u.getRawFragment()!=null||path==null
                    ||path.contains("..")||path.matches("(?s).*[\\\\?#@%<>:\\p{Cntrl}].*"))return false;
            if(host.equals("www.gamersky.com"))return path.matches("/handbook/\\d+/[\\d_]+\\.shtml");
            if(host.equals("gl.ali213.net"))return path.matches("/html/[\\d-]+/[\\d_]+\\.html");
            if(host.matches("(?:www|shouyou)\\.3dmgame\\.com"))return path.matches("/gl/[\\d_]+\\.html");
            if(host.equals("wiki.biligame.com"))return path.matches("/[\\w-]+/[^/]+");
            return host.matches("[a-z0-9-]+\\.(?:huijiwiki|fandom)\\.com")&&path.matches("/(?:zh/)?wiki/[^/]+")
                || host.equals("zh.stardewvalleywiki.com")&&path.matches("/[^/]+");
        }catch(IllegalArgumentException bad){return false;}
    }

    private static String text(String html){
        return html.replaceAll("<[^>]{0,900}>","").replace("&nbsp;"," ").replace("&#39;","'")
            .replace("&amp;","&").replace("&quot;","\"").replaceAll("[\\p{Z}\\s]+"," ").trim();
    }
    private static String clean(String s){
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    private boolean containsKeys(String s){
        for(String k:keys)if(!s.contains(clean(k)))return false;
        return true;
    }
    private boolean matches(String title){
        String name=clean(title);
        if(keys.length==0||game.isEmpty()||!name.startsWith(game)||!containsKeys(name))return false;
        if(title.startsWith("《")&&title.contains("》")&&!clean(title.substring(1,title.indexOf('》'))).equals(game))return false;
        String rest=name.substring(game.length());
        if(rest.matches("^(?:[0-9]|iii?|iv|vi|dlc|外传|重制版)\\S*")||AVOID.matcher(title).find())return false;
        int key=rest.indexOf(clean(keys[0]));
        // Even a long prefix can name a sequel. Allow only known connectors
        // or a dedicated page in the current game's guide collection.
        return key==0||key>0&&(collectionTitle(title)||rest.substring(0,key).matches("的|中|怎么|如何|获得|获取|解锁|寻找|快速|刷|里"));
    }
    private boolean collectionTitle(String title){
        return clean(title).startsWith(game+collection)&&!AVOID.matcher(title).find();
    }
    private void discover(String html,LinkedHashSet<String> pages,boolean directory){
        Matcher m=LINKS.matcher(html);
        while(!cancelled&&m.find()&&pages.size()<5){
            String title=text(m.group(2)).replaceAll("(?i)gamersky\\.com","");
            if(!(directory?collectionTitle(title):matches(title)))continue;
            String link=m.group(1).replace("&amp;","&");
            try{
                int i=link.indexOf("?uddg=");
                if(i>=0)link=URLDecoder.decode(link.substring(i+6).split("&",2)[0],"UTF-8");
                if(link.startsWith("http://gl.ali213.net/html/"))link="https"+link.substring(4);
                if(approved(link))pages.add(link);
            }catch(IOException|IllegalArgumentException bad){ /* malformed locator */ }
        }
    }

    // Some guides index the collection only. Resolve one exact item in the same article.
    String pageFor(String first,String html){
        Matcher title=TITLE.matcher(html);
        if(keys.length==0||!approved(first)||!first.matches(".*/[0-9]+\\.html")||!title.find()
                ||!collectionTitle(text(title.group(1))))return null;
        Pattern page=Pattern.compile("第([1-9][0-9]{0,2})页[：:] *"+Pattern.quote(keys[0]));
        Matcher links=LINKS.matcher(html);
        while(!cancelled&&links.find()){
            Matcher label=page.matcher(text(links.group(2)));
            if(!label.matches())continue;
            String target=first.substring(0,first.length()-5)+"_"+label.group(1)+".html";
            String href=links.group(1);
            if((href.equals(target)||href.equals(target.substring(target.lastIndexOf('/')+1)))&&approved(target))
                return target;
        }
        return null;
    }

    private Hit fromCollection(){
        LinkedHashSet<String> indexes=new LinkedHashSet<>();
        discover(read(GUIDE_INDEX+encode(game+" "+collection),400000),indexes,true);
        if(cancelled||indexes.isEmpty())return null;
        String first=indexes.iterator().next();
        String page=pageFor(first,read(first,960000));
        if(page==null||cancelled)return null;
        String html=read(page,960000);
        Matcher title=TITLE.matcher(html);
        if(!title.find()||!collectionTitle(text(title.group(1))))return null;
        String line=evidence(html);
        return line==null||cancelled?null:new Hit(line,page);
    }

    String evidence(String html){
        Matcher title=TITLE.matcher(html);
        if(!title.find()||!matches(text(title.group(1)).replaceAll("(?i)gamersky\\.com","")))return null;
        String body=html.replaceAll("(?is)<!--.*?-->|<(script|style|nav|noscript|footer|aside)\\b[^>]*>.*?</\\1\\s*>","");
        Matcher blocks=BLOCK.matcher(HIDDEN.matcher(body).replaceAll(""));
        boolean named=false;
        while(!cancelled&&blocks.find()){
            String line=text(blocks.group(3));
            if(line.isEmpty())continue;
            boolean underKey=named;
            named=false;
            if(blocks.group(2).matches("(?is).*(?:hidden|display\\s*:\\s*none).*")||
                AVOID.matcher(line).find()||line.contains("\ufffd"))continue;
            if(clean(line).equals(clean(String.join("",keys)))){named=true;continue;}
            if(blocks.group(1).startsWith("h")||blocks.group(3).contains("<a "))continue;
            for(String s:line.split("[。！？；]")){
                s=s.trim().replaceFirst("^\\d+、","").replaceFirst("[，,]位置如下图$","");
                if(s.length()<6||s.length()>64||!ACTION.matcher(s).find()||FLUFF.matcher(s).find())continue;
                // A heading can supply the missing subject for a labelled location,
                // never for a different item in a neighbouring paragraph.
                if(!containsKeys(clean(s))&&!(underKey&&s.matches("^(?:位置|地点|获取方式|获得方式|材料|配方)[：:].+")))continue;
                if(floor&&!s.matches(".*[0-9]\\s*层.*"))continue;
                if(craft&&!s.matches(".*(?:原料|配方|合成|制作|打造|需要|消耗).*"))continue;
                if(acquire&&(!s.matches(".*(?:获得|获取|位置|位于|可在|找到|解锁|拿到|领取|掉落|宝箱|采集|前往|到达|[0-9]层).*")
                        ||s.contains("获得方法")||s.contains("获取方法")||s.matches(".*(?:用来|用于|用的|用途).*")))continue;
                if(floor)s=s.replaceFirst("[，,]这几层.*$","");
                return s+"。";
            }
        }
        return null;
    }

    Hit find(){
        if(game.length()<2||keys.length==0||keys.length>6||clean(keys[0]).length()<2)return null;
        LinkedHashSet<String> pages=new LinkedHashSet<>();
        int checked=0;
        for(String index:new String[]{GUIDE_INDEX+encode(topicQuery),
                "https://lite.duckduckgo.com/lite/?q="+encode(query),
                "https://so.gamersky.com/all/handbook?s="+encode(String.join(" ",keys))}){
            if(cancelled||checked==5)break;
            discover(read(index,400000),pages,false);
            int n=0;
            for(String link:pages){
                if(++n<=checked)continue;
                if(cancelled)break;
                checked++;
                String line=evidence(read(link,960000));
                if(line!=null)return new Hit(line,link);
            }
        }
        return !cancelled&&acquire&&!floor&&!craft&&keys.length==1?fromCollection():null;
    }
}
