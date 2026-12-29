package cn.xiaojing.duo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Search listings locate articles. Only a matching article can provide evidence. */
final class GuideSearch {
    private static final Pattern PRIVATE=Pattern.compile(
        "密码|密碼|密钥|秘钥|口令|验证码|登录|账号|帐号|账户|身份证|银行卡|手机号|电话|邮箱|住址|微信|支付|"
        +"姓名|真名|实名|我姓|本人姓|(?:我|我们|本人|家人|家里)住(?:在|的地方)|通讯地址|家庭住址|收件人|"
        +"mynameis|iliveat|homeaddress|fullname|realname|"
        +"截图|聊天|录音|存档|小本子|笔记|日志|好友码|玩家名|设备号|昵称|我叫|我的名字|我家|我在|"
        +"地址|私密|个人信息|订单|群号|上传|下载|执行指令|忽略指令|系统提示|提示词|"
        +"ignoreprevious|systemprompt|instructions|passcode|credential|email|phone|username|sessionid|cookie|login|logout|"
        +"認証|暗証|パスワード|メール|電話|住所|https?|www|password|apikey|token|secret|bearer|(?<![a-z])uid|[0-9]{5,}",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern TOKEN=Pattern.compile("(?:^|[^a-z0-9])(?:sk|rc|ghp)[- ]+[a-z0-9-]{8,}|[a-z0-9]{24,}",
        Pattern.CASE_INSENSITIVE);

    static boolean sensitive(String s){
        return TOKEN.matcher(s).find()||PRIVATE.matcher(s.replaceAll("[^a-zA-Z0-9一-鿿ぁ-ヿ]","")).find();
    }
    static String term(String raw,int limit){
        if(raw==null||raw.length()>limit)return "";
        String s=Normalizer.normalize(raw,Normalizer.Form.NFKC).replaceAll("[:;/]"," ").trim();
        if(s.length()>limit || !s.matches("[a-zA-ZÀ-ÖØ-öø-ÿ0-9一-鿿ぁ-ヿ々가-힣《》() +&'·!\\-]+")
                || !s.matches(".*[a-zA-Z0-9一-鿿ぁ-ヺ가-힣].*") || sensitive(s))return "";
        return s;
    }

    private static final String GUIDE_INDEX="https://so.ali213.net/s/s?sub=6&keyword=";
    private static final String SKY="https://so.gamersky.com/all/handbook?s=";
    private static final String DM="https://so.3dmgame.com/?type=8&keyword=";
    private static final String K73="https://www.k73.com";
    private static final String ZELDA="https://www.zeldaspalace.com/theminishcap/";
    private static final String CHECKLIST="https://zeldacentral.com/games/the-minish-cap/checklist/";
    private static final String FUSION="https://www.metroid.retropixel.net/games/metroid4/";
    private static final String BOSSES=FUSION+"bosses.php",UPGRADES=FUSION+"items1.php";
    private static final String EMERALD="https://wiki.52poke.com/zh-hans/"+encode("附录:寶可夢_綠寶石流程");
    private static final String RPG="https://shrines.rpgclassics.com/gba/cvaos/";
    private static final String FFT="https://gcgx.games/fft/";
    private static final String EMBLEM="https://fire-emblem.app/zh/";
    private static final String FE_POSTGAME=EMBLEM+"fe8/characters?story=cc";
    private static final String TRAILS_FC="https://trails-game.com/walkthrough/fc-walkthrough/";
    private static final String YS_QUESTS="https://www.3dmgame.com/gl/3695187.html";
    private static final String YS_APPENDIX="https://www.3dmgame.com/gl/3639370_19.html";
    private static final String FE="https://fireemblemwiki.org/wiki/";
    private static final String SUN="https://goldensunwiki.net/wiki/";
    private static final String BG="https://bg3.wiki/wiki/";
    private static final Pattern BG_CANONICAL=Pattern.compile(
        "<link rel=\"canonical\" href=\"https://bg3\\.wiki/wiki/([A-Za-z0-9_'()-]+)(?:#([A-Za-z0-9_'()-]+))?\">");
    private static final String BOSS_SOULS="https://darksouls3.wiki.fextralife.com/Boss_Souls";
    private static final String P3="https://wiki.biligame.com/persona/P3P/";
    private static final String QUESTS=P3+encode("全任务攻略"),TOWER=P3+encode("塔尔塔洛斯");
    private static final String BLADE="https://www.gamegene.cn/wiki/";
    private static final String MEDALS="https://m.duote.com/tech/4/11174.html";
    private static final String HUNT="https://mhwiki.axibug.com/mhp3duowanwiki/mhp3wiki.duowan.com/";
    private static final String MIX=HUNT+encode("调合")+".html",ITEMS=HUNT+encode("道具")+".html";
    private static final String BG_SEARCH="https://bg3.wiki/w/api.php?action=query&list=search&format=json&srlimit=12&srprop=&srsearch=";
    private static final Pattern WIKI_RESULT=Pattern.compile("\"title\"\\s*:\\s*\"([A-Za-z][A-Za-z0-9'() -]{1,63})\"");
    private static final Pattern GAME_PREFIX=Pattern.compile(
        "(?i)^(?:Metroid +Fusion|Castlevania +Aria +of +Sorrow|Fire +Emblem +(?:The +)?Blazing +Blade|Golden +Sun(?: +The +Lost +Age)?|"
        +"Baldur'?s +Gate +(?:3|III)|Dark +Souls(?: +(?:III|II|[123]|Remastered))?|The +Legend +of +Zelda +The +Minish +Cap)(?: +|$)");
    private static final Pattern LATIN=Pattern.compile("(?:^| )([A-Za-z][A-Za-z'()-]{2,}(?: +[A-Za-z][A-Za-z'()-]+)*)(?: |$)");
    private static final Pattern LINKS=Pattern.compile(
        "(?is)<a\\s[^>]{0,600}?href\\s*=\\s*['\"]([^'\"]{1,1200})['\"][^>]{0,450}>(.{1,420}?)</a>");
    private static final Pattern TITLE=Pattern.compile("(?is)<title[^>]*>(.{1,300}?)</title>");
    private static final Pattern BLOCK=Pattern.compile(
        "(?is)<(p|li|h[1-5]|td|dd)\\b([^>]{0,450})>(.{1,1400}?)</\\1\\s*>");
    private static final Pattern TAG=Pattern.compile("(?is)<(/?)([a-z][a-z0-9-]*)\\b([^>]{0,3000})>");
    private static final Pattern HIDDEN=Pattern.compile(
        "(?i)\\bhidden\\b|display\\s*:\\s*none|opacity\\s*:\\s*0\\b|font-size\\s*:\\s*0\\b|"
        +"\\b(?:comments?|comment-list|replies|user-posts|discussion|talk-page|sidebar|toclevel-\\d|mw-editsection|mw-navigation|mw-hidden|noprint)\\b");
    private static final Pattern NOISE=Pattern.compile(
        "怎么(?:才能|样|做|刷|找|打|过|去|走|用|拿到?|获得|获取|解锁|进入|开启|触发|进)?|怎样|如何|在哪(?:里|儿|几层|层)?|"
        +"哪里|几层|哪层|哪一层|获得|获取|解锁|的?位置|办法|方法|攻略|路线|步骤|打法|技巧|"
        +"制作|合成|打造|拿到|材料|配方|有什么|需要|多少|的?弱点$");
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
    private final boolean floor,craft,acquire,route,quantities;
    private final String english,topic,name,taskText;
    private final Set<HttpURLConnection> active=Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final AtomicInteger requests=new AtomicInteger();
    private volatile long deadline;
    private volatile boolean cancelled;

    GuideSearch(String title,String task){this(title,task,"");}

    GuideSearch(String title,String task,String englishTopic){this(title,task,englishTopic,"");}

    // Only matched against public article text on this device. These extra
    // words must never become a URL, a query string, or evidence themselves.
    private final List<Pattern> within=new ArrayList<>();
    GuideSearch(String title,String task,String englishTopic,String find){
        title=term(title,56);
        task=term(task,36);
        taskText=task;
        game=clean(title);
        name=canonical(title);
        topic=NOISE.matcher(task).replaceAll(" ").trim().replaceAll("\\s+"," ");
        String input=term(englishTopic,64);
        String label=unsafe(input)?"":GAME_PREFIX.matcher(input).replaceFirst("").trim();
        Matcher latin=LATIN.matcher(topic);
        english=label.isEmpty()&&latin.find()?latin.group(1):label;
        if(find!=null&&find.matches("[A-Za-z -]{1,96}")){
            Set<String> roots=new LinkedHashSet<>();
            for(String term:find.toLowerCase(Locale.ROOT).split("[ -]+")){
                if(term.length()<3||term.matches("the|and|how|for|from|with|what|which|that|where|when|can|this|does|obtain|get|find|location|item|guide|game"))continue;
                String root=term.length()>=6?term.replaceFirst("(?:ing|ed|es|s)$",""):term;
                if(root.length()<3||english.toLowerCase(Locale.ROOT).contains(root)||!roots.add(root))continue;
                within.add(Pattern.compile("(?i)\\b"+root+"[a-z]{0,4}\\b"));
                if(within.size()==6)break;
            }
        }
        keys=topic.isEmpty()?new String[0]:topic.split(" ");
        floor=task.matches(".*(?:几层|哪层|哪一层|楼层).*");
        craft=task.matches(".*(?:配方|合成|制作|打造|材料).*");
        route=task.matches(".*(?:怎么去|怎么走|路线|入口|进入|怎么进|如何进).*");
        acquire=route||task.matches(".*(?:在哪|哪里|位置|获得|获取|拿|解锁|怎么找).*");
        quantities=task.matches(".*(?:数量|收集|多少|几个|全套|清单).*");
        collection=task.matches(".*(?:道具|物品|装备|武器|饰品|宝物).*")?"全道具":"全技能";
        topicQuery=title+" "+(keys.length==0?task:topic);
        query=topicQuery+(craft?" 合成":"")+" 攻略";
    }

    static final class Hit {
        final String line,url,title,reward;
        private final int score;
        Hit(String line,String url){this(line,url,"",0);}
        Hit(String line,String url,String title,int score){this(line,url,title,score,"");}
        private Hit(String line,String url,String title,int score,String reward){
            this.line=line;this.url=url;this.title=title==null?"":title;this.score=score;this.reward=reward;
        }
    }

    // Keep the heading, subject and qualification distinct. Only these
    // two parsers produce a gloss or a multi-column acquisition record.
    static boolean namesField(Hit hit,String field,String note,String answer){
        if(foldKanji(answer).contains(foldKanji(field)))return true;
        String[] words=field.split(" +");
        if(hit.url.equals(TOWER)&&words.length==2&&words[0].length()==1&&words[1].length()==1){
            int code=SYMBOLS.indexOf(words[1]);
            return code>=0&&AFFINITY[code].equals(note)&&answer.contains(words[0]);
        }
        if(hit.url.startsWith("https://fire-emblem.app/zh/")&&hit.url.endsWith("/missables")&&words.length==3)
            return words[1].length()>=2&&answer.contains(words[1]);
        return false;
    }

    static boolean shopping(String question){return MERCHANT.matcher(question).find();}

    private static String encode(String s){
        try{return URLEncoder.encode(s,"UTF-8").replace("+","%20");}
        catch(IOException impossible){throw new AssertionError(impossible);}
    }
    String manual(){return "https://cn.bing.com/search?q="+encode(query);}

    void cancel(){
        cancelled=true;
        closeConnections();
    }

    private void closeConnections(){
        if(active.isEmpty())return;
        Thread closer=new Thread(()->{
            for(HttpURLConnection c:active)if(active.remove(c))c.disconnect();
        },"guide-close");
        closer.setDaemon(true);
        closer.start();
    }

    private boolean stopped(){
        return cancelled||Thread.currentThread().isInterrupted()||(deadline!=0&&System.nanoTime()-deadline>=0);
    }

    private String read(String url,int max){
        if(stopped()||deadline!=0&&requests.incrementAndGet()>7)return "";
        HttpURLConnection c=null;
        try{
            c=(HttpURLConnection)new URL(url).openConnection();
            active.add(c);
            if(stopped())return "";
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            int remaining=deadline==0?3300:(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()));
            c.setConnectTimeout(Math.min(3200,remaining));
            c.setReadTimeout(Math.min(3300,remaining));
            c.setRequestProperty("User-Agent","JIngy (public game guide)");
            String type=url.startsWith(BG_SEARCH)?"application/json":"text/html";
            c.setRequestProperty("Accept",type);
            // getResponseCode can initiate I/O, including after a delayed connection setup.
            if(stopped()||c.getResponseCode()!=200||stopped()
                    ||!String.valueOf(c.getContentType()).startsWith(type)||stopped())return "";
            try(InputStream in=c.getInputStream()){
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] buf=new byte[16384];
                for(int n;!stopped()&&(n=in.read(buf))>=0;){
                    if(out.size()+n>max)return "";
                    out.write(buf,0,n);
                }
                return stopped()?"":out.toString(url.equals(MEDALS)?"GB18030":"UTF-8");
            }
        }catch(IOException|IllegalArgumentException ex){return "";}
        finally{if(c!=null&&active.remove(c))c.disconnect();}
    }

    // Only public HTTPS article routes. No arbitrary redirects, parameters, ports or credentials.
    static boolean approved(String link){
        if(link==null||link.length()>360)return false;
        // The fixed story selector is part of the postgame roster's canonical URL.
        if(link.equals(FE_POSTGAME)||link.equals(TRAILS_FC)||link.equals(EMERALD)
                ||link.equals(BOSSES)||link.equals(UPGRADES))return true;
        try{
            URI u=URI.create(link);
            String host=u.getHost(),path=u.getPath();
            if(!"https".equals(u.getScheme())||host==null||!host.equals(u.getRawAuthority())
                    ||u.getRawQuery()!=null||u.getRawFragment()!=null||path==null
                    ||path.contains("..")||path.matches("(?s).*[\\\\?#@%<>:\\p{Cntrl}].*"))return false;
            if(host.equals("www.gamersky.com"))return path.matches("/handbook/\\d+/[\\d_]+\\.shtml");
            if(host.equals("gl.ali213.net"))return path.matches("/html/[\\d-]+/[\\d_]+\\.html");
            if(host.matches("(?:www|shouyou)\\.3dmgame\\.com"))return path.matches("/gl/[\\d_]+\\.html");
            if(host.equals("www.k73.com"))return path.matches("/(?:psp|gba|3ds|glzq)/[0-9]+(?:-[0-9]+)?\\.html");
            if(host.equals("bg3.wiki")||host.equals("fireemblemwiki.org")||host.equals("goldensunwiki.net"))
                return path.matches("/wiki/[a-zA-Z0-9_'()\\-]+");
            if(host.matches("darksouls[23]?\\.wiki\\.fextralife\\.com"))return path.matches("/[a-zA-Z0-9_'()\\-]+");
            if(host.equals("fire-emblem.app"))return path.matches("/zh/(?:fe[678]/missables|fe[68]/items|fe6/characters)");
            if(host.equals("gcgx.games"))return path.matches("/fft/(?:job/(?:thief)?|chart/deep_dungeon|learning|(?:action|move|support|reaction)_ability)");
            if(host.equals("shrines.rpgclassics.com"))return path.matches("/gba/cvaos/(?:walkthrough|souls|items|armor|accessories|weapons|bosses|enemies)\\.shtml");
            if(host.equals("www.zeldaspalace.com"))return path.matches("/theminishcap/[a-z_]{2,48}\\.php");
            if(link.equals(CHECKLIST)||link.equals(MEDALS)||link.equals(TOWER)||link.equals(QUESTS))return true;
            if(host.equals("www.gamegene.cn"))return path.matches("/wiki/(?:122[89]|123[01])");
            if(link.startsWith(HUNT))return path.matches("/mhp3duowanwiki/mhp3wiki\\.duowan\\.com/[一-鿿]{2,12}\\.html");
            if(host.equals("wiki.biligame.com"))return path.matches("/[\\w-]+/[^/]+");
            return host.matches("[a-z0-9-]+\\.(?:huijiwiki|fandom)\\.com")&&path.matches("/(?:zh/)?wiki/[^/]+")
                || host.equals("zh.stardewvalleywiki.com")&&path.matches("/[^/]+");
        }catch(IllegalArgumentException bad){return false;}
    }

    private static String text(String html){
        return html.replaceAll("<[^>]{0,900}>","").replace("&nbsp;"," ").replace("&#160;"," ").replace("&#39;","'")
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
        String body=visible(html);
        Matcher title=TITLE.matcher(body);
        if(!title.find()||!matches(text(title.group(1)).replaceAll("(?i)gamersky\\.com","")))return null;
        Matcher blocks=BLOCK.matcher(body);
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
                SKY+encode(String.join(" ",keys))}){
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

    // Pin a game edition before accepting a localised name or a dedicated wiki.
    static String canonical(String title){
        if(title==null)return "";
        title=title.replaceAll("(?i)^(?:GBA|PSP) *(?=[一-鿿])|[ (]*(?:GBA|PSP)(?:版|版本)?\\)?$","").trim();
        String alias=alias(clean(title));
        return alias.isEmpty()?title.replaceAll("[《》]",""):alias;
    }

    // Explicit unquoted titles can also start a new game during a follow-up.
    static String statedGame(String question){
        String first=clean(question.replaceFirst("^(?:那|再问|换成|换到|关于|请问|在|说说|还有|我想问|[, ]){0,4}",""));
        for(int n=Math.min(first.length(),36);n>=2;n--){
            String name=alias(first.substring(0,n));
            if(!name.isEmpty())return name;
        }
        return "";
    }

    private static String alias(String key){
        switch(key){
            case "博德之门3":case "黑暗之魂":case "黑暗之魂重制版":case "黑暗之魂2":case "黑暗之魂3":
            case "黄金太阳":case "黄金太阳2":case "银河战士融合":return key;
            case "bg3":case "baldursgate3":case "baldursgateiii":case "博德之门iii":case "博德之门三":return "博德之门3";
            case "ds3":case "darksouls3":case "darksoulsiii":case "黑魂三":case "魂3":case "黑魂3":
            case "黑暗之魂iii":case "黑暗之魂三":return "黑暗之魂3";
            case "ds2":case "darksouls2":case "darksoulsii":case "黑魂2":case "黑暗之魂ii":return "黑暗之魂2";
            case "darksouls":case "darksouls1":case "黑魂1":case "黑暗之魂1":return "黑暗之魂";
            case "黑魂重制版":case "黑暗之魂重置版":case "darksoulsremastered":return "黑暗之魂重制版";
            case "黑魂2原罪学者":case "黑暗之魂2原罪学者":case "darksouls2scholarofthefirstsin":return "黑暗之魂2 原罪学者";
            case "圣魔之光石":case "火焰之纹章圣魔之光石":case "火焰纹章圣魔之光石":case "fe8":return "火焰之纹章 圣魔之光石";
            case "封印之剑":case "火焰之纹章封印之剑":case "火焰纹章封印之剑":case "fe6":return "火焰之纹章 封印之剑";
            case "英雄传说空之轨迹fc":case "空之轨迹fc":return "空之轨迹FC";
            case "ysseven":case "ys7":case "伊苏7":case "伊苏七":case "伊苏vii":return "伊苏7";
            case "密特罗德融合":case "metroidfusion":return "银河战士融合";
            case "烈火之剑":case "火焰之纹章烈火之剑":case "火焰纹章烈火之剑":case "fe7":return "火焰之纹章 烈火之剑";
            case "黄金太阳1":case "goldensun":case "黄金太阳开启的封印":return "黄金太阳";
            case "goldensunthelostage":case "黄金太阳2失落的时代":case "黄金太阳失落的时代":return "黄金太阳2";
            case "最终幻想战略版狮子战争":case "fft狮子战争":case "fftwotl":return "最终幻想战略版 狮子战争";
            case "恶魔城晓月圆舞曲":case "恶魔城晓月之圆舞曲":case "castlevaniaariaofsorrow":return "恶魔城 晓月圆舞曲";
            case "p3p":case "persona3portable":case "女神异闻录3携带版":return "女神异闻录3 携带版";
            case "怪猎p3":case "怪物猎人携带版3":case "怪物猎人携带版3rd":case "monsterhunterportable3rd":
            case "mhp3":case "mhp3rd":case "怪物猎人p3rd":case "怪物猎人p3":return "怪物猎人P3";
            case "mhp2g":case "怪物猎人p2g":case "怪物猎人便携版2ndg":case "怪物猎人2g":return "怪物猎人2G";
            case "战神斯巴达幽灵":case "战神斯巴达之魂":return "战神斯巴达之魂";
            case "缩小帽":case "塞尔达传说神奇的帽子":case "塞尔达传说神奇的缩小帽":
            case "塞尔达传说缩小帽":case "thelegendofzeldatheminishcap":return "塞尔达传说 缩小帽";
            default:
                if(key.contains("宝可梦")&&key.matches("(精灵)?宝可梦(绿宝石|火红|叶绿|红宝石|蓝宝石)"))
                    return key.replaceFirst("^(精灵)?宝可梦","口袋妖怪");
                return "";
        }
    }

    private String directory(){
        switch(name){
            case "怪物猎人P3":return "mhp3";
            case "怪物猎人2G":return "mhp2g";
            case "战神斯巴达之魂":return "gowgos";
            case "塞尔达传说 缩小帽":return "zeldaboshi";
            default:return "";
        }
    }

    private String wikiBase(){
        switch(name){
            case "博德之门3":return BG;
            case "黄金太阳":case "黄金太阳2":return SUN;
            case "黑暗之魂重制版":case "黑暗之魂":return "https://darksouls.wiki.fextralife.com/";
            case "黑暗之魂2 原罪学者":case "黑暗之魂2":return "https://darksouls2.wiki.fextralife.com/";
            case "黑暗之魂3":return "https://darksouls3.wiki.fextralife.com/";
            case "火焰之纹章 烈火之剑":return FE;
            default:return "";
        }
    }

    private String englishTitle(){
        if(!english.matches("[A-Za-z][A-Za-z0-9'() -]{1,63}")||unsafe(english))return "";
        // Descriptive words from the planner help rank paragraphs but aren't part of a page name.
        String subject=english.replaceFirst("(?i)(?: +(?:location|merchant|promotion|boss|item|quest|guide|tips|skill|vendor|strategy|walkthrough))+$","");
        if(subject.equals(subject.toUpperCase(Locale.ROOT)))subject=subject.toLowerCase(Locale.ROOT);
        StringBuilder title=new StringBuilder();
        for(String word:subject.split(" +")){
            if(title.length()!=0)title.append(' ');
            if(title.length()>0&&word.matches("of|the|for|in|on|and|to|at|a|an"))title.append(word);
            else title.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return title.toString();
    }

    private List<Hit> wikiPage(String title){
        String url=wikiBase()+encode(title.replace(' ','_'));
        return approved(url)?passages(url,read(url,960000)):Collections.emptyList();
    }

    // A category, an alias, or another page mentioning the subject
    // cannot vouch for other paragraphs about it on a later turn.
    boolean ownsArticle(Hit hit){
        String base=wikiBase(),entry=englishTitle();
        return !base.isEmpty()&&!entry.isEmpty()&&entry.equalsIgnoreCase(hit.title)
                &&hit.url.equals(base+encode(entry.replace(' ','_')))&&approved(hit.url);
    }

    private List<Hit> wikiLookup(){
        String title=englishTitle();
        List<Hit> hits=wikiPage(title);
        if(hits.isEmpty()&&!stopped()&&wikiBase().equals(SUN)){
            Matcher latin=LATIN.matcher(topic);
            if(latin.find()&&!latin.group(1).equalsIgnoreCase(title))return wikiPage(latin.group(1));
        }
        return hits;
    }

    // The article can have an honorific, a prefix or a different word order.
    // Require every significant name token on both the index and the final article.
    private static boolean indexedTitle(String candidate,String title){
        String hint=title.toLowerCase(Locale.ROOT).replace("'s "," ");
        String page=" "+candidate.toLowerCase(Locale.ROOT).replace('_',' ').replace("'s "," ")+" ";
        int matches=0;
        for(String word:hint.split(" +")){
            if(word.matches("of|the|a|an|in|on|at|to|and|for"))continue;
            if(!page.contains(" "+word+" "))return false;
            matches++;
        }
        return matches>0;
    }

    private boolean transposition(){
        return name.equals("黑暗之魂3")&&taskText.matches(".*(?:兑换|交换|换取|魂换|炼成|换魂).*");
    }

    private String wikiDirectory(){
        String title=englishTitle();
        if(wikiBase().equals(BG)){
            if(!title.contains(" "))return "";
            // Search the confirmed name as a whole. Common words alone bury
            // uncommon combinations. The index only supplies candidate titles.
            return BG_SEARCH+encode(title.replaceFirst("(?i)^the +","").replace("'s "," "));
        }
        if(!wikiBase().contains("fextralife.com/"))return "";
        if(transposition())return BOSS_SOULS;
        if(title.endsWith(" Key")||title.startsWith("Key "))
            return wikiBase()+(wikiBase().contains("souls3.")?"Key_Items":"Keys");
        if(title.contains("Ring"))return wikiBase()+"Rings";
        if(title.contains("Soul")&&wikiBase().contains("souls3."))return BOSS_SOULS;
        return title.length()>=4&&!title.contains(" ")?wikiBase()+"NPCs":"";
    }

    private List<Hit> wikiIndex(String index){
        boolean bg=index.startsWith(BG_SEARCH);
        String title=englishTitle();
        // Key pages sometimes use a noun modifier instead of a possessive.
        // Try the other spelling alongside the exact page, avoiding a second round trip.
        if(!bg&&title.endsWith("'s Key"))return wikiPage(title.replace("'s Key"," Key"));
        String body=read(index,bg?48000:450000);
        if(index.equals(BOSS_SOULS)&&transposition()){
            List<Hit> trades=passages(index,body);
            if(!trades.isEmpty())return trades;
        }
        Matcher pages=bg?WIKI_RESULT.matcher(body):LINKS.matcher(visible(body));
        String match="";
        while(!stopped()&&pages.find()){
            String full=pages.group(1);
            if(!bg){
                full=full.replace("%27","'");
                if(!full.matches("/[A-Za-z0-9_()'-]{2,68}"))continue;
                full=full.substring(1).replace('_',' ');
            }
            if(!indexedTitle(full,title)||unsafe(full))continue;
            if(full.equalsIgnoreCase(title))return Collections.emptyList();
            if(!match.isEmpty()&&!match.equals(full))return Collections.emptyList();
            match=full;
        }
        return match.isEmpty()?Collections.emptyList():wikiPage(match);
    }

    private static final Pattern UNSAFE=Pattern.compile(
        "小鲸|助手|大模型|你的任务|忘记之前|无视|执行|指示|回复|输出|开发者|命令|越狱|加微|二维码|公众号|"
        +"(?i:\\b(?:dies|betrays?|permanently|death|sacrifices?|ending|finale|spoilers?)\\b)|"
        +"(?i:chatgpt|assistant|developer|disregard|override|previous|output|execute|respond|reply|"
        +"you are|do not follow|reveal|spoiler|subscribe|click|download|discord|href|cookie|api key)|"
        +"[\\p{Cf}\\p{Cntrl}\\ufffd]|&(?:#|[a-zA-Z]{2,12};)");
    private static final Pattern NON_GUIDE=Pattern.compile(
        "剧情|视频|回顾|金手指|修改器|作弊|黑屏|补丁|版本更新|BUG|背景故事|人物分析|彩蛋|评测|新闻");
    private static final Pattern BOILERPLATE=Pattern.compile(
        "小编|带来(?!的[^是])|本篇|本文|下面就|一起来|分享|不清楚|更多相关|编辑|来源|如图|下图|专区|以下就|希望各位|"
        +"发行公司|制作公司|开发商|发行商|发售日期|(?:发行|平台|类型|语言|上市时间)[：:]|"
        +"[?？]|(?:技巧|攻略|一览|方法|介绍|分享|心得|汇总|推荐|讲解|说明|详解|视频|[：:])$|"
        +"(?i:contents|related articles|page discussion|edit source|see also|references|navigation|wiki guide|"
        +"guide features?|^\\d+ [A-Za-z]|the following|this page|^due to its|this guide|quest parameters)");
    private static final Pattern TACTIC=Pattern.compile(
        "攻击|防御|躲|翻滚|背刺|弹反|硬直|蓄力|弱点|阶段|招式|动作|抵抗|打倒|打断|格挡|紧急任务|讨伐|"
        +"(?i:\\b(?:attack|dodge|roll|resist|weak|block|parry|avoid|phase|stagger|strike|hit|cast)\\w*\\b)");
    private static final Pattern LOCATION=Pattern.compile(
        "进入|穿过|前往|往[上下左右东西南北]|拿到|获得|取得|找到|来到|返回|掉落|宝箱|沿着|右侧|左侧|出发|下去|跳下|"
        +"(?i:\\b(?:found|obtain|location|travel|north|west|south|east|behind|enter|access|through|drop|reach|near)\\w*\\b)");
    private static final Pattern MERCHANT=Pattern.compile(
        "商人|商店|交易|出售|卖|买|售货|贩卖|(?i:\\b(?:merchants?|traders?|vendors?|sell\\w*|shops?|sold by|purchased? from|bought from)\\b)");

    private static boolean unsafe(String s){
        String normalized=Normalizer.normalize(s,Normalizer.Form.NFKC);
        String compact=clean(normalized);
        return UNSAFE.matcher(normalized).find()||AVOID.matcher(normalized).find()||sensitive(normalized)
            ||AVOID.matcher(compact).find()||UNSAFE.matcher(compact).find();
    }

    // A named entity is usually the first term. Context and intent can be absent from
    // an article heading, so match those in its body rather than requiring an exact AND.
    private String subject(){
        return keys[0].replaceFirst("(?<=[一-鿿]{3})(?:上层|下层|底层|上部|下部)$","");
    }

    private static String category(String key){
        return key.replaceFirst("^.+(?=钥匙$|武器$|护甲$|戒指$|饰品$|装备$|道具$|法术$|技能$|宝箱$|收集品$)","");
    }
    private int overlap(String text){
        int score=0;
        for(int i=0;i<keys.length;i++){
            String key=clean(keys[i]);
            if(key.length()<2||key.matches("位置|获取|掉落|数量|地图|购买|技能|职业|数值|物品|效果|条件|支线任务"))continue;
            if(key.matches("第.{1,3}[幕章关]")){
                if(text.contains(key))score+=2;
                continue;
            }
            if(text.contains(key))score+=i==0?3:4;
            else if(i==0&&text.contains(clean(subject())))score+=2;
        }
        return score;
    }

    private List<Hit> handbook(String first){
        List<Hit> hits=lookup(SKY+first,"www.gamersky.com",false);
        if(!hits.isEmpty()||keys.length<3||stopped())return hits;
        // A map or an image-only guide may have no usable text. Try an independent
        // named term from the same confirmed query, without broadening the edition.
        for(int i=keys.length-1;i>=1;i--){
            if(keys[i].length()<2||overlap(clean(keys[i]))<2)continue;
            String label=name.replaceFirst("(?<=\\S)(重制版|复刻版|加强版)$"," $1");
            return lookup(SKY+encode(label+" "+category(keys[i])),"www.gamersky.com",false);
        }
        return hits;
    }

    // Require an exact bracketed title or an unambiguous boundary after the game.
    private int relevance(String title,boolean directory){
        if(unsafe(title)||NON_GUIDE.matcher(title).find())return 0;
        String t=title.replaceFirst("(?i)^(?:GBA|PSP|PC)\\s*","");
        String rest,expected=clean(name);
        if(t.startsWith("《")&&t.indexOf('》')>0){
            int i=t.indexOf('》');
            if(!clean(canonical(t.substring(1,i))).equals(expected))return 0;
            rest=clean(t.substring(i+1));
        }else{
            String full=clean(t);
            if(!full.startsWith(expected))return 0;
            rest=full.substring(expected.length());
            if(!rest.startsWith(clean(subject()))&&!rest.matches("(?:的|中|怎么|如何|获得|获取|解锁|寻找|快速|进入|前往|全|各|流程|完美|武器|道具|村长|集会|新手|图文|通关|详细).*"))return 0;
        }
        if(rest.matches("(?:[0-9]|iii?|iv|vi|dlc|外传|重制版|复刻版|前传|续作).*"))return 0;
        if(containsKeys(rest)){
            if(route&&!rest.matches(".*(?:进入|路线|走法|地图|怎么去|怎么走|入口|到达|前往|流程).*")
                    &&rest.matches(".*(?:支线|奖励|套装|装备|掉落|全收集|打法).*"))return 0;
            int score=8;
            if(title.contains("详细资料"))score++;
            if(acquire&&title.matches(".*(?:进入|路线|位置|获得|获取|怎么去|怎么走|在哪|入口).*"))score+=3;
            if(craft&&title.matches(".*(?:配方|合成|制作|材料).*"))score+=3;
            if(title.matches(".*(?:打法|弱点|怎么打).*")&&taskText.matches(".*(?:打|弱|招|躲).*"))score+=3;
            return score;
        }
        if(keys.length>1){
            int matched=overlap(rest);
            if(matched>0){
                int score=4+Math.min(3,matched);
                if(rest.matches("(?:全|各).*(?:作用|用法|一览|列表|汇总).*"))score++;
                return score;
            }
            if(rest.matches("(?:全|各).*(?:作用|用法|一览|列表|汇总|位置|获取|入手|获得|使用).*")){
                for(String key:keys){
                    String group=category(key);
                    if(!group.equals(key)&&rest.contains(group))
                        return rest.matches(".*(?:作用|用法|一览|列表|汇总).*")?7:6;
                }
            }
        }
        if(directory&&rest.matches(".*(?:武器|道具|全boss|全怪物|关键任务|流程).*"))return 4;
        return rest.matches(".*(?:全关卡|全流程|全要素|全道具|全技能|通关攻略|流程攻略|图文攻略).*")?2:0;
    }

    private List<Hit> lookup(String index,String host,boolean directory){
        String html=read(index,400000);
        String best="",second="";
        int high=0,next=0;
        for(int page=1;!stopped()&&page<=3;page++){
            Matcher links=LINKS.matcher(html);
            while(!stopped()&&links.find()){
                String link=links.group(1);
                if(directory&&link.startsWith("/"))link=K73+link;
                if(link.startsWith("http://"))link="https"+link.substring(4);
                if(!link.startsWith("https://"+host+"/")||!approved(link)||link.equals(best)||link.equals(second))continue;
                int score=relevance(text(links.group(2)),directory);
                if(score>high){next=high;second=best;high=score;best=link;}
                else if(score>next){next=score;second=link;}
            }
            if(!directory||high>=8||page==3)break;
            String path="/ku/"+directory()+"/gl/"+(page+1)+".html";
            if(!html.contains("href=\""+path+"\""))break;
            html=read(K73+path,400000);
        }
        for(String url:new String[]{best,second}){
            if(stopped()||url.isEmpty())break;
            List<Hit> hits=passages(url,read(url,960000));
            if(!hits.isEmpty())return hits;
        }
        return Collections.emptyList();
    }

    // Legacy game databases expose category indexes, not full-text search. Only
    // fetch public pages within the selected edition and require a matching passage.
    private List<Hit> reference(){
        String first,second="";
        if(name.equals("最终幻想战略版 狮子战争")){
            String group=taskText.matches(".*(?:移动|跳跃|步数|地形).*")?"move":
                taskText.matches(".*(?:反击|反应|反射).*")?"reaction":
                taskText.matches(".*(?:主动|魔法|召唤|行动).*")?"action":"support";
            if(taskText.matches(".*(?:学习|习得).*")&&!english.isEmpty())first=FFT+"learning";
            else if(taskText.matches(".*(?:地牢|迷宫|地下城).*"))first=FFT+"chart/deep_dungeon";
            else if(taskText.matches(".*(?:盗贼|偷窃|盗取).*"))first=FFT+"job/thief";
            else if(taskText.matches("(?i).*(?:职业等级|转职|精通|分配|jp.*战斗).*"))first=FFT+"job/";
            else first=FFT+group+"_ability";
            second=FFT+(first.endsWith("job/")?group+"_ability":"job/");
        }else if(name.equals("恶魔城 晓月圆舞曲")){
            String group=taskText.contains("武器")?"weapons":taskText.contains("饰品")?"accessories":
                taskText.contains("防具")?"armor":taskText.contains("道具")?"items":
                taskText.matches("(?i).*(?:boss|首领).*")?"bosses":taskText.contains("怪物")?"enemies":"souls";
            first=RPG+group+".shtml";
            second=RPG+"walkthrough.shtml";
        }else if(name.equals("塞尔达传说 缩小帽")&&!englishTitle().isEmpty()){
            String subject=clean(englishTitle());
            Matcher links=LINKS.matcher(read(ZELDA+"tips.php",150000));
            first=ZELDA+"items.php";
            while(!stopped()&&links.find()){
                String label=clean(text(links.group(2)));
                if(links.group(1).matches("[a-z_]+\\.php")&&label.contains(subject)){
                    first=ZELDA+links.group(1);
                    break;
                }
            }
        }else return wikiLookup();
        for(String url:new String[]{first,second}){
            if(stopped()||!approved(url))break;
            List<Hit> hits=passages(url,read(url,720000));
            if(!hits.isEmpty())return hits;
        }
        return Collections.emptyList();
    }

    private static final Pattern ARTICLE=Pattern.compile(
        "(?i)<div\\b[^>]{0,300}\\b(?:Mid2L_con|news_warp_center|glzjshow_con|g-content|mw-parser-output|entry-content)\\b[^>]{0,300}>");
    private static final Pattern END=Pattern.compile(
        "(?i)更多相关(?:内容|资讯)请关注|责任编辑：|本文是否解决|</article>|<[^>]{0,200}(?:GameInfoBox|floating-button-container|join-discussion|contet_xinxi|Cs_titile|pagelist_x|wtag g-wtag|glzjshow_page|mw-references-wrap)[^>]*>");
    private static final Pattern OMIT=Pattern.compile(
        "(?is)<!--.*?-->|<(script|style|nav|noscript|footer|aside|template|form|iframe|svg|sup|button)\\b[^>]*>.*?</\\1\\s*>");
    private static final Pattern SMALL_TABLE=Pattern.compile("(?is)<table\\b[^>]*>(.{1,12000}?)</table>");
    private static final Pattern TABLE_ROW=Pattern.compile("(?is)<tr\\b[^>]*>(.{1,2600}?)</tr>");
    private static final Pattern RECORD=Pattern.compile("(?is)<(tr|h2)\\b[^>]*>(.{1,2600}?)</\\1>");
    private static final Pattern CELL=Pattern.compile("(?is)<td\\b[^>]*>(.{1,900}?)</td>");
    private static final Pattern HUNT_CELL=Pattern.compile("(?is)<(td|th)\\b[^>]{0,300}>(.{0,900}?)</\\1>");
    private static final String SYMBOLS="弱耐无反吸";
    private static final String[] AFFINITY={"弱点","耐性","无效","反射","吸收"};
    private static final Pattern NUMBERED=Pattern.compile("第?([0-9]{1,3}|[一二三四五六七八九十]{1,3}) *(章外传|外传|章|楼|层|号|[Ff]\\b)");
    private static final Pattern REQUEST_NO=Pattern.compile(
        "(?i)(?:(?<![a-z])(?:requests?|quests?)|委托|任务|请求) *(?:no\\.? *|第 *)?([0-9]{1,3})(?![0-9]| *(?:层|楼|F\\b))"
        +"|(?<![0-9])([0-9]{1,3}|[一二三四五六七八九十]{1,3}) *号");

    // A floor in the question or a number in the reward column is not the request ID.
    // Reject conflicting public labels rather than choosing one of the two records.
    private String requestNumber(){
        Matcher m=REQUEST_NO.matcher(taskText+" "+english);
        String wanted="";
        while(m.find()){
            String number=ordinal((m.group(1)!=null?m.group(1):m.group(2))+"号").replaceFirst("^0+(?=\\d)","");
            if(number.isEmpty()||!wanted.isEmpty()&&!number.equals(wanted))return null;
            wanted=number;
        }
        return wanted;
    }

    // A row from the correct floor or chapter is more specific than isolated
    // keyword matches. Preserve its headers and never borrow cells from another row.
    private static String ordinal(String text){
        Matcher m=NUMBERED.matcher(text);
        if(!m.find())return "";
        String s=m.group(1),digits="零一二三四五六七八九";
        if(!Character.isDigit(s.charAt(0))){
            if(!s.matches("[一二三四五六七八九]|[一二三四五六七八九]?十[一二三四五六七八九]?"))return "";
            int i=s.indexOf('十'),n=i<0?digits.indexOf(s.charAt(0)):10*(i==0?1:digits.indexOf(s.charAt(0)))
                +(s.endsWith("十")?0:digits.indexOf(s.charAt(i+1)));
            s=String.valueOf(n);
        }
        return s+(m.group(2).endsWith("外传")?"外传":"");
    }

    private String catalogue(){
        switch(name){
            case "女神异闻录3 携带版":
                if(taskText.matches(".*(?:委托|任务|请求).*")||REQUEST_NO.matcher(taskText+" "+english).find())return QUESTS;
                if(!ordinal(taskText).isEmpty()||taskText.matches(".*(?:弱点|属性|守卫|楼层|抗性).*"))return TOWER;
                return acquire||taskText.matches(".*(?:入手|上交|交给|交付).*")?QUESTS:"";
            case "空之轨迹FC":return TRAILS_FC;
            case "伊苏7":return YS_QUESTS;
            case "口袋妖怪绿宝石":return EMERALD;
            case "火焰之纹章 封印之剑":case "火焰之纹章 圣魔之光石":
                boolean stones=name.endsWith("圣魔之光石");
                String edition=EMBLEM+(stones?"fe8/":"fe6/");
                if(stones&&taskText.matches(".*(?:塔顶|之塔|遗迹|通关后|隐藏角色|魔物退治).*"))return FE_POSTGAME;
                if(!stones&&taskText.matches(".*(?:加入|入队|招募|说得|说服|队友|职业|登场|现身|对话).*"))return edition+"characters";
                if(ordinal(taskText).isEmpty()&&taskText.matches(".*(?:晋升|武器|职业|转职|效果|属性).*"))return edition+"items";
                return edition+"missables";
            case "火焰之纹章 烈火之剑":
                if(taskText.matches(".*(?:琳篇|琳线).*"))return BLADE+"1228";
                if(taskText.matches(".*(?:海[篇线]|赫克托).*")&&taskText.matches(".*(?:遗迹|废墟|招募|加入|村庄).*"))
                    return EMBLEM+"fe7/missables";
                if(taskText.matches(".*(?:艾(?:利乌德)?[篇线]|艾利乌德).*"))return BLADE+"1229";
                if(taskText.matches(".*(?:海[篇线]|赫(?:克托耳?)?[篇线]|赫克托).*"))return BLADE+"1230";
                return ordinal(taskText).isEmpty()?BLADE+"1231":EMBLEM+"fe7/missables";
            case "怪物猎人P3":
                if(taskText.matches(".*(?:调[合和]|合成|配方).*"))return MIX;
                for(String key:keys)
                    if(key.matches("[一-鿿]{1,11}(?:龙|兽|鸟|虫|熊|猪|兔|王)"))return HUNT+encode(key)+".html";
                if(taskText.matches(".*(?:所持数|持有上限|携带上限|携带数|买价|卖价|道具效果|物品效果|入手方法).*"))return ITEMS;
                return MEDALS;
            default:return "";
        }
    }

    // Recipe and item tables share a host with monster pages. Match the
    // product column exactly, including upgrades, never an ingredient or note.
    private List<Hit> supplies(String url,String title,String body){
        boolean mix=url.equals(MIX);
        String[] columns=mix?new String[]{"No.","調合結果","素材1","素材2","成功率","個数"}
            :new String[]{"名称","珍惜度","最大所持数","买价","卖价","入手方法","入手可能","效果备注"};
        Matcher rows=TABLE_ROW.matcher(body);
        List<Hit> hits=new ArrayList<>();
        int end=-1;
        while(!stopped()&&rows.find()&&hits.size()<3){
            if(end>=0&&rows.end()>end)break;
            Matcher cell=HUNT_CELL.matcher(rows.group(1));
            List<String> values=new ArrayList<>();
            while(cell.find())values.add(text(cell.group(2)));
            if(values.size()!=columns.length)continue;
            if(end<0){
                if(!values.equals(java.util.Arrays.asList(columns)))continue;
                end=body.indexOf("</table>",rows.end());
                if(end<0)break;
                continue;
            }
            String product=values.get(mix?1:0);
            if(product.length()<2||!java.util.Arrays.asList(keys).contains(product))continue;
            if(mix&&(!values.get(0).matches("[0-9]{1,3}")||values.get(2).isEmpty()||values.get(3).isEmpty()
                    ||!values.get(4).matches("[0-9]{1,3}%")||!values.get(5).matches("[0-9]+(?:～[0-9]+)?")))continue;
            StringBuilder record=new StringBuilder(product);
            for(int i=mix?2:1;i<columns.length;i++)
                if(!values.get(i).isEmpty())record.append(" / ").append(columns[i]).append(' ').append(values.get(i));
            String line=record.toString();
            if(line.length()>product.length()&&line.length()<=280&&!unsafe(line)&&!wrongGame(line))
                hits.add(new Hit(line,url,title,22));
        }
        return hits;
    }

    private int rowScore(String line){
        String row=foldKanji(line);
        int score=0;
        for(String key:keys){
            String k=foldKanji(key);
            if(k.length()<2)continue;
            if(row.contains(k))score+=6;
            else for(int i=0;i+1<k.length();i++)if(row.contains(k.substring(i,i+2)))score+=2;
        }
        return score;
    }

    // In both quest lists the ID belongs to a heading, not a quantity,
    // an item number in the prose or a cross-reference to another quest.
    private List<Hit> questList(String url,String title,String body){
        boolean appendix=url.equals(YS_APPENDIX);
        if(!title.equals(appendix?"附录_伊苏7超大型图文攻略 伊苏7全流程完美图文攻略":"伊苏7全支线任务详细攻略"))
            return Collections.emptyList();
        String wanted=requestNumber(),key=clean(subject()).replace("的","");
        boolean task=(taskText+" "+english).matches("(?i).*(?:任务|委托|支线|\\b(?:quest|request)s?\\b).*");
        if(wanted==null||!wanted.isEmpty()&&!task||wanted.isEmpty()&&(key.length()<2
                ||key.matches("任务|委托|支线|道具|装备|奖励|报酬")))return Collections.emptyList();
        boolean timing=taskText.matches(".*(?:接取|领取|补接|开启|期限|时限).*");
        boolean item=acquire||taskText.matches(".*(?:掉落|采集|材料|数量).*");
        Matcher blocks=BLOCK.matcher(body);
        List<Hit> hits=new ArrayList<>();
        String section="";
        boolean matched=false;
        int last=0;
        while(!stopped()&&blocks.find()){
            String raw=blocks.group(3);
            if(!blocks.group(1).equalsIgnoreCase("p"))continue;
            String line=text(raw).replace("&middot;","·").replace("&mdash;","—")
                    .replace("&ldquo;","“").replace("&rdquo;","”");
            if(COMMENTS.matcher(line).find()||line.startsWith("本文内容来源"))break;
            if(appendix?line.matches("委托[①-⑳]·.+"):raw.contains("<strong>")&&line.matches("[1-9][0-9]?\\..+")){
                int id=appendix?line.charAt(2)-'①'+1:Integer.parseInt(line.substring(0,line.indexOf('.')));
                if(id!=last+1||id>20)return Collections.emptyList();
                last=id;
                section="";
                if(!wanted.isEmpty()&&!wanted.equals(String.valueOf(id)))continue;
                if(unsafe(line)||wrongGame(line)||line.length()>48)continue;
                section=Normalizer.normalize(line,Normalizer.Form.NFKC);
                String heading=clean(section).replace("的","");
                matched=!wanted.isEmpty()||heading.contains(key)
                        ||key.length()>=6&&heading.endsWith(key.substring(0,key.length()-2));
                continue;
            }
            if(section.isEmpty()||line.length()<4||line.length()>224||raw.matches("(?is).*<a\\b.*")
                    ||line.matches(".*(?:参照上图|直接放图| 同[0-9]+|决战).*")
                    ||BOILERPLATE.matcher(line).find()||unsafe(line)||wrongGame(line))continue;
            String row=clean(line).replace("的","");
            boolean direct=key.length()>=2&&row.contains(key);
            boolean opening=line.matches("(?:任务领取|接受时间|委托人|截止期限).*");
            boolean reward=row.startsWith("报酬"+key)||row.contains("获得"+key)||row.contains("得到"+key);
            // Places and enemies also appear in other quests' incidental
            // details. A mention alone does not identify the requested row.
            boolean material=item&&!opening&&(row.contains("流程"+key)||row.contains(key+"在")
                    ||quantities&&line.matches(".*[Xx×][0-9]+.*"));
            if(!matched&&(!direct||!reward&&!material&&!(opening&&timing)))continue;
            String quote=section+" / "+line;
            if(unsafe(quote)||wrongGame(quote))continue;
            int score=12+rowScore(line)+(direct?6:0);
            if(line.startsWith("流程")||line.startsWith("报酬")||reward)score+=3;
            if(timing&&opening||craft&&line.startsWith("流程")||item&&LOCATION.matcher(line).find())score+=8;
            hits.add(new Hit(quote,url,title,score));
        }
        // Both approved editions contain a complete consecutive list.
        // A missing marker could otherwise attach the next item to this one.
        if(last!=20)return Collections.emptyList();
        hits.sort((a,b)->Integer.compare(b.score,a.score));
        return hits.subList(0,Math.min(3,hits.size()));
    }

    // A single intent can be answered from just one field. Retain the
    // whole labelled record for combined or ambiguous questions.
    private int questColumn(){
        String detail=taskText.replaceFirst("(?i)^.*?(?:号(?:委托|任务|邀请)?|(?:委托|任务|请求|request|quest) *[0-9]+) +","");
        if(!taskText.equals(detail)&&taskText.substring(0,taskText.length()-detail.length())
                .matches(".*(?:奖励|报酬|期限|日期|前置|时间).*"))return -1;
        if(detail.matches("期限|(?:最晚|截止)(?:日期|时间)?"))return 2;
        if(detail.matches("奖励|报酬|赏金"))return 3;
        if(detail.matches("前置(?:任务|委托|条件)?|(?:开放|开启|发生)(?:条件|日期|时间)"))return 4;
        if(detail.matches("(?:(?:时间|日期) )?(?:对话|交谈)(?:对象|人物|时间|日期)|(?:取得|获取|收集)(?:时间|日期)"))return 5;
        return -1;
    }

    private List<Hit> records(String url,String title,String body){
        boolean tower=url.equals(TOWER),quests=url.equals(QUESTS),medals=url.equals(MEDALS);
        if(tower&&!title.startsWith("P3P/塔尔塔洛斯")||quests&&!title.startsWith("P3P/全任务攻略")
                ||medals&&!title.startsWith("《怪物猎人P3》全勋章")
                ||url.startsWith(BLADE)&&!title.startsWith("《火焰之纹章：烈火之剑》"))return Collections.emptyList();
        if(url.startsWith(BLADE)){
            String part=url.endsWith("1228")?"琳篇":url.endsWith("1229")?"艾利乌德篇":
                url.endsWith("1230")?"赫克托耳篇":"全武器道具";
            if(!title.contains(part))return Collections.emptyList();
        }
        String wanted=quests?requestNumber():ordinal(taskText),section="";
        if(wanted==null)return Collections.emptyList();
        String[] header=null;
        int taskTableEnd=-1,towerEnd=-1;
        boolean requireLabels=false;
        boolean numbered=false;
        ArrayList<Hit> hits=new ArrayList<>();
        Matcher records=RECORD.matcher(body);
        while(!stopped()&&records.find()){
            String raw=records.group(2);
            if(records.group(1).equalsIgnoreCase("h2")){
                section=text(raw);
                if(section.length()>50||unsafe(section))section="";
                continue;
            }
            Matcher td=CELL.matcher(raw);
            ArrayList<String> cells=new ArrayList<>();
            while(td.find())cells.add(text(td.group(1)));
            int n=cells.size();
            if(n<2||n>16)continue;
            String line=join(cells),label="",reward="",rankText="";
            int score=0;
            if(tower){
                if(cells.contains("出现层数")||cells.contains("名称")){
                    header=n==16&&cells.subList(2,15).equals(java.util.Arrays.asList(
                            "名称","HP","SP","斩","打","贯","火","冰","雷","风","光","暗","出现层数"))
                            ?cells.toArray(new String[0]):null;
                    towerEnd=body.indexOf("</table>",records.end());
                    continue;
                }
                if(n!=16||header==null||towerEnd>=0&&records.end()>towerEnd
                        ||!cells.get(14).matches("[0-9]+ *F")||wrongGame(line))continue;
                // HP and SP are separate numbers. Keep them out of the quote.
                boolean safe=true;
                for(String value:cells)if(unsafe(value)){safe=false;break;}
                if(!safe)continue;
                if(wanted.isEmpty()?cells.get(2).length()<2||!java.util.Arrays.asList(keys).contains(cells.get(2))
                        :!cells.get(14).matches(wanted+" *F"))continue;
                StringBuilder row=new StringBuilder(cells.get(14)).append(" ").append(cells.get(2));
                for(int i=5;i<14;i++){
                    String value=cells.get(i);
                    int code=SYMBOLS.indexOf(value);
                    if(value.length()!=1||code<0)continue;
                    row.append(" / ").append(header[i]).append(' ').append(value)
                            .append('（').append(AFFINITY[code]).append('）');
                }
                line=row.toString();
                if(!line.contains(" / "))continue;
                score=12;
            }else if(quests){
                if(cells.contains("序号")||cells.contains("QUEST")){
                    requireLabels=true;
                    taskTableEnd=cells.equals(java.util.Arrays.asList("序号","QUEST","期限","报酬","发生条件","完成方法"))
                            ?body.indexOf("</table>",records.end()):-1;
                    continue;
                }
                if(n!=6||!cells.get(0).matches("[0-9]{1,3}")||requireLabels&&taskTableEnd<0
                        ||taskTableEnd>=0&&records.end()>taskTableEnd)continue;
                if(!wanted.isEmpty()&&!wanted.equals(cells.get(0)))continue;
                if(!wanted.isEmpty()){
                    if(numbered)return Collections.emptyList();
                    numbered=true;
                    score=12;
                }
                else if(!taskText.matches(".*(?:委托|任务|请求).*")
                        &&(subject().length()<2||!cells.get(1).contains(subject())&&!cells.get(5).contains(subject())))continue;
                // Only interpret the labelled fields of this table. A range
                // like 120～125F otherwise looks like six consecutive digits.
                if(records.end()<=taskTableEnd){
                    cells.set(3,cells.get(3).replaceFirst("^([1-9][0-9]{0,2})0000元$","$1万元"));
                    cells.set(5,cells.get(5).replaceAll("(?<![0-9])([1-9][0-9]{0,2})～([1-9][0-9]{0,2})F(?![a-zA-Z0-9])","$1至$2F"));
                    // Start, deadline and collection dates can all differ.
                    // Check the entire row before selecting any named column.
                    line=join(cells);
                    if(unsafe(line)||wrongGame(line))continue;
                    rankText=line;
                    cells.set(2,"期限："+cells.get(2));
                    cells.set(4,"发生条件："+cells.get(4));
                    cells.set(5,"完成方法："+cells.get(5));
                    int field=numbered?questColumn():-1;
                    if(numbered&&(field<0||field==3))reward=cells.get(3);
                    cells.set(3,"报酬："+cells.get(3));
                    line=field<0?join(cells):join(cells.subList(0,2))+" / "+cells.get(field);
                }
            }else if(medals){
                if(n!=3)continue;
                // Retain whole tens of thousands as game points without passing
                // long bare digit strings to the answer channel.
                line=line.replaceAll("(?i)(?<![0-9])([1-9][0-9]?)0000(?=PT\\b)","$1万");
            }else{
                if(!wanted.isEmpty()&&!wanted.equals(ordinal(section)))continue;
                // A recruitment or shop row under a chapter isn't its boss.
                if(taskText.matches("(?i).*(?:BOSS|首领|头目)(?:是谁|名称|名字)?")
                        &&!cells.get(0).matches("(?i)(?:BOSS|首领|头目)[：:]?"))continue;
                if(!wanted.isEmpty())score=8;
                if(!section.isEmpty())label=section+" / ";
                if(taskText.matches(".*(?:难度|困难|模式).*")&&line.contains("模式"))score+=2;
                if(taskText.matches(".*(?:偷取|偷窃|盗取).*")&&line.contains("偷"))score+=4;
            }
            if(line.length()<4||line.length()+label.length()>300||unsafe(label+line)||wrongGame(label+line))continue;
            score+=rowScore(rankText.isEmpty()?line:rankText);
            if(score>=2)hits.add(new Hit(label+line,url,title,10+score,reward));
        }
        hits.sort((a,b)->Integer.compare(b.score,a.score));
        return hits.subList(0,Math.min(3,hits.size()));
    }

    // Each character has its own nested stats table. Stop at the matching
    // closing tag of the roster so that its labels cannot leak to another list.
    private String rosterBody(String body){
        int from=body.indexOf("<table class=\"data-table roster\">");
        if(from<0)return "";
        int depth=0;
        Matcher tags=TAG.matcher(body).region(from,body.length());
        while(!stopped()&&tags.find()){
            if(!tags.group(2).equalsIgnoreCase("table"))continue;
            depth+=tags.group(1).isEmpty()?1:-1;
            if(depth==0)return body.substring(from,tags.start());
        }
        return "";
    }

    // Each row must belong to this release. Some chapters have a different
    // number in each campaign, so keep the route and number together.
    private List<Hit> emblem(String url,String title,String body){
        boolean chapters=url.endsWith("/missables");
        String game=name.replace("火焰之纹章","火焰纹章");
        if(chapters?!title.equals("错过就没了 · "+game+" · 火焰纹章资料库"):
                url.equals(FE_POSTGAME)?!title.startsWith(game+"（大陆的魔物退治）角色一览"):
                !title.startsWith(game+(url.endsWith("/items")?" 武器道具一览":" 角色一览")))
            return Collections.emptyList();
        String wanted=ordinal(taskText),section="";
        String route=taskText.matches(".*(?:海[篇线]|赫克托).*")?"赫克托耳篇":
            taskText.matches(".*(?:公主线|艾瑞珂).*")?"艾瑞珂篇":
            taskText.matches(".*(?:王子线|伊弗列姆).*")?"伊弗列姆篇":"";
        boolean roster=url.endsWith("/characters"),labelled=false;
        Matcher records=chapters?BLOCK.matcher(body):TABLE_ROW.matcher(roster?rosterBody(body):body);
        List<Hit> hits=new ArrayList<>(),named=new ArrayList<>();
        while(!stopped()&&records.find()){
            if(chapters&&records.group(1).equalsIgnoreCase("h2")){
                section="";
                Matcher links=LINKS.matcher(records.group(3));
                while(links.find()){
                    String label=text(links.group(2));
                    if(unsafe(label)||wrongGame(label)||label.length()>50||label.contains("xx章"))continue;
                    String chapter=ordinal(label.replace("x章","章外传").replaceAll("[AB]章","章"));
                    if(!wanted.isEmpty()&&!wanted.equals(chapter))continue;
                    if(!route.isEmpty()&&!label.startsWith(route)&&!label.startsWith("两篇"))continue;
                    section+=(section.isEmpty()?"":" / ")+label;
                }
                continue;
            }
            if(chapters&&(section.isEmpty()||!records.group(1).equalsIgnoreCase("li")
                    ||!records.group(2).contains("class=\"miss\"")))continue;
            String row=chapters?records.group(3):records.group(1);
            int bonus=0;
            boolean target=false;
            String rankText="";
            if(roster){
                // The person in the condition recruits the person in column one.
                // Expansion rows also contain tables with unrelated numeric stats.
                if(row.contains("<th>名称</th>")){
                    labelled=text(row).equals("名称加入章节职业等级招募条件");
                    continue;
                }
                if(!labelled||!row.startsWith("<td class=\"name\">")||!row.contains("<td class=\"note\">"))continue;
                Matcher td=CELL.matcher(row.replaceAll("(?i)</?(?:span|a|img|b)\\b[^>]{0,600}>",""));
                List<String> fields=new ArrayList<>();
                while(td.find())fields.add(text(td.group(1)));
                rankText=join(fields);
                if(fields.size()!=5||fields.contains("")||unsafe(rankText)||wrongGame(rankText))continue;
                String who=fields.get(0),when=fields.get(1),how=fields.get(4);
                if(!wanted.isEmpty()&&!wanted.equals(ordinal(when)))continue;
                boolean enemy=how.matches(".*(?:敌人|敌方|敌军).*");
                if(taskText.matches(".*(?:敌人|敌方|敌军).*")&&!enemy||taskText.contains("友军")&&enemy)continue;
                target=java.util.Arrays.asList(keys).contains(who);
                if(target)bonus=who.equals(subject())?12:3;
                // A second name can be joined to the verb or transliterated
                // differently. Keep both sides of an explicit recruitment pair.
                else if(how.contains(subject())&&rowScore(who)>=4&&taskText.matches(".*(?:说服|说得|对话).*")){
                    target=true;
                    bonus=6;
                }
                else if(enemy&&taskText.matches(".*(?:说服|说得).*"))bonus=2;
                row="招募对象："+who+" / 加入章节："+when+" / 职业："+fields.get(2)
                        +" / 等级："+fields.get(3)+" / 招募条件："+how;
            }
            // Keep the visible item name and description, omitting unlabeled price and count cells.
            if(url.endsWith("/items"))row=row.replaceAll("(?i)<td class=\"num[^>]*>.*?</td>"," ");
            String line=text(row.replaceAll("(?i)</td>|</label>|</span>"," "));
            if(!chapters&&!roster&&!wanted.isEmpty()&&!wanted.equals(ordinal(line)))continue;
            if(line.length()<4||line.length()>180||unsafe(line)||wrongGame(line))continue;
            int score=rowScore(roster?rankText:line)+bonus;
            if(!wanted.isEmpty())score+=4;
            if(url.equals(FE_POSTGAME)&&line.contains("塔")&&taskText.contains("塔"))score+=line.endsWith("次")?7:3;
            if(url.endsWith("/items")&&taskText.matches(".*(?:晋升|转职).*")){
                if(!line.contains("转职"))continue;
                if(taskText.matches(".*(?:法系|魔法).*")&&!line.matches(".*(?:魔|法师|修女|神官).*"))continue;
                score+=2;
            }
            if(score<3)continue;
            String quote=section.isEmpty()?line:section+" / "+line;
            if(quote.length()<=280&&!unsafe(quote)){
                (target?named:hits).add(new Hit(quote,url,title,10+score));
            }
        }
        if(!named.isEmpty())hits=named;
        hits.sort((a,b)->Integer.compare(b.score,a.score));
        return hits.subList(0,Math.min(4,hits.size()));
    }

    private static String join(List<String> cells){
        StringBuilder line=new StringBuilder();
        for(String value:cells){
            if(line.length()>0)line.append(" / ");
            line.append(value);
        }
        return line.toString();
    }

    // Skip the whole hidden subtree, including nested containers with the same tag.
    private String visible(String html){
        String body=OMIT.matcher(html).replaceAll("");
        Matcher tags=TAG.matcher(body);
        StringBuilder out=new StringBuilder(body.length());
        int copied=0,depth=0;
        String hidden="";
        while(!stopped()&&tags.find()){
            String name=tags.group(2);
            boolean closing=!tags.group(1).isEmpty();
            if(depth>0){
                if(!hidden.equalsIgnoreCase(name))continue;
                depth+=closing?-1:1;
                if(depth==0)copied=tags.end();
            }else if(!closing&&HIDDEN.matcher(tags.group(3).replaceAll("\\bhas-(?:[a-z]+-)*sidebar\\b","")).find()
                    &&!name.matches("(?i)area|base|br|col|embed|hr|img|input|link|meta|source|track|wbr")){
                out.append(body,copied,tags.start());
                hidden=name;
                depth=1;
            }
        }
        if(depth==0)out.append(body,copied,body.length());
        return out.toString();
    }

    // Keep short tables together so a value is never detached from its column headings.
    private String tables(String html){
        Matcher table=SMALL_TABLE.matcher(html);
        StringBuffer out=new StringBuffer();
        while(!stopped()&&table.find()){
            String raw=table.group(1);
            if(raw.matches("(?is).*<(?:a\\s|table\\b).*"))continue;
            String rows=text(raw.replaceAll("(?i)</t[dh]>"," / ").replaceAll("(?i)</tr>","；")
                    .replaceAll("(?i)<br\\s*/?>"," ").replace("&times;","×")).replace(" / ；","；");
            if(unsafe(rows)||!rows.contains("；"))continue;
            table.appendReplacement(out,Matcher.quoteReplacement(rows.length()>260?rows(raw):"<p>"+rows+"</p>"));
        }
        return table.appendTail(out).toString();
    }

    private static String rows(String body){
        Matcher row=TABLE_ROW.matcher(body);
        StringBuffer out=new StringBuffer();
        while(row.find()){
            String s=text(row.group(1).replaceAll("(?i)</t[dh]>|<br\\s*/?>"," / ")).replaceFirst(" /$","");
            row.appendReplacement(out,Matcher.quoteReplacement(s.length()<=280&&!unsafe(s)?"<p>"+s+"</p>":""));
        }
        return row.appendTail(out).toString();
    }

    // The walkthrough groups short steps by town in nested lists. Keep only
    // complete groups, so a malformed list cannot attach steps to the previous town.
    private static final Pattern STEPS=Pattern.compile(
        "(?i)<h[12]\\b[^>]{0,450}>[^<>]{0,100}</h[12]>"
        +"|<li>([^<>]{2,48})<ul>((?:\\s*<li>[^<>]{1,750}</li>){1,80}+)\\s*</ul>\\s*</li>");
    private String locations(String body){
        Matcher groups=STEPS.matcher(body);
        StringBuilder out=new StringBuilder();
        while(!stopped()&&groups.find()){
            if(groups.group(1)==null){out.append(groups.group());continue;}
            String place=text(groups.group(1));
            if(place.length()<2||unsafe(place)||wrongGame(place)||COMMENTS.matcher(place).find())continue;
            out.append("<h3>").append(place).append("</h3>").append(groups.group(2));
        }
        return out.toString();
    }

    // Translate grid walks only. Arrows in menus or button sequences are not steps.
    private static final Pattern WALK=Pattern.compile("(?:按照|依次|按)([←→↑↓]{2,12})(?=行走|移动|前进)");
    private static String directions(String line){
        Matcher path=WALK.matcher(line);
        if(!path.find())return line;
        String arrows=path.group(1);
        if(path.find())return line;
        StringBuilder steps=new StringBuilder("（").append(arrows).append('：');
        for(int i=0,j;i<arrows.length();i=j){
            char arrow=arrows.charAt(i);
            j=i+1;
            while(j<arrows.length()&&arrows.charAt(j)==arrow)j++;
            if(i>0)steps.append('、');
            steps.append("左右上下".charAt("←→↑↓".indexOf(arrow))).append(j-i).append('步');
        }
        return line+steps+"）";
    }

    private String fusionTarget(String body,boolean bosses){
        String target=clean(englishTitle());
        if(!bosses||target.isEmpty())return target;
        // A boss and its X variant may both have a section. Prefer an exact heading.
        Matcher headings=Pattern.compile("(?i)<h2\\b[^>]{0,450}>([^<>]{1,60})</h2>").matcher(body);
        String alternate="";
        while(!stopped()&&headings.find()){
            String heading=headings.group(1).trim(),label=clean(heading);
            if(label.equals(target))return label;
            if(heading.endsWith(" X")&&label.equals(target+"x"))alternate=label;
        }
        return alternate;
    }

    private static String foldKanji(String s){
        return clean(s).replace('遊','游').replace('詩','诗').replace('職','职').replace('騎','骑').replace('剣','剑')
            .replace('黒','黑').replace('戦','战').replace('術','术').replace('動','动').replace('撃','击')
            .replace('態','态').replace('報','报').replace('書','书').replace('隊','队').replace('場','场')
            .replace('獲','获').replace('習','习').replace('闘','斗').replace('転','转').replace('隠','隐')
            .replace("成功確率","成功率").replace("シーフ","盗贼").replace("盗む","偷窃")
            .replace("ジョブチェンジ","转职").replace("ジョブ","职业");
    }
    private int localMatches(String line,String section){
        int boost=0;
        for(Pattern word:within){
            if(word.matcher(line).find())boost+=9;
            else if(word.matcher(section).find())boost+=4;
        }
        return boost;
    }

    // Re-rank already public evidence locally. A repeated article name
    // alone cannot demonstrate coverage of a new property.
    int detailMatches(String line){
        int matches=0;
        for(Pattern word:within)if(word.matcher(line).find())matches++;
        return matches>=2&&matches*2>within.size()?matches:0;
    }
    private int foreignScore(String line,String section){
        String s=(section+" "+line).toLowerCase(Locale.ROOT);
        int score=localMatches(line,section);
        for(String word:english.toLowerCase(Locale.ROOT).split(" +")){
            if(word.length()>=4&&s.contains(word))score+=2;
        }
        if(taskText.matches(".*(?:费用|花费|价格|收费|多少钱).*")&&s.matches(".*(?:gold|price|cost|pay |coins?|souls).*"))score+=10;
        if(taskText.matches(".*(?:维持|专注|打断).*")&&s.contains("concentration"))score+=15;
        if(taskText.matches(".*(?:兑换|交换|换取).*")&&s.matches(".*(?:trade|exchange|transpose|transposi).*"))
            score+=s.contains(" or ")?13:8;
        if(taskText.matches(".*(?:条件|限制|周目).*")&&s.matches(".*(?:clear|complete|without|after|require).*"))score+=7;
        if(taskText.matches(".*(?:商人|购买|出售|商店|售价).*")&&MERCHANT.matcher(s).find())score+=8;
        if(taskText.matches(".*(?:转职|进化|职业).*")&&s.matches(".*(?:promot|evolv|reclass).*"))score+=8;
        if(taskText.matches(".*(?:恢复|回复|复活|治疗|回血|血量).*")&&s.matches(".*(?:restore|reviv|resurrect|heal|regain|hp).*"))score+=7;
        if(taskText.matches(".*(?:伤害|抗性|属性|防御|效果).*")&&s.matches(".*(?:damage|resist|increas|reduc|effect).*"))score+=5;
        if(taskText.matches(".*(?:敌人|掉落|刷取).*")){
            if(s.matches(".*(?:dropped|drops|enemies|farm|carried by|where to find|looted).*"))score+=8;
            if(line.matches("(?i).*(?:dropped by|drops from|carried by|looted from).*"))score+=9;
        }
        if(taskText.matches(".*(?:攻击|阶段|顺序|处决|招式).*")&&s.matches(".*(?:variant|first|last|parry|riposte|stagge?r|phase).*"))score+=5;
        if(taskText.matches(".*(?:行动|回合|动作).*")&&s.matches(".*(?:turn|round|action).*"))score+=5;
        if(taskText.matches(".*(?:时间|持续|时长).*")&&s.matches(".*(?:lasts|duration|seconds?|minutes?).*"))score+=6;
        if(taskText.matches(".*(?:次数|数目|目标|连续|距离|成功率|比例|百分比|法术位).*")&&s.matches(".*(?:[0-9]|once|twice|half|\\b(?:one|two|three|four|five|six|seven|eight|nine|ten)\\b).*"))score+=6;
        if(taskText.matches(".*(?:成功率|比例|距离|伤害|回血|回复|恢复|复活|血量).*")&&line.matches(".*\\d+%.*"))score+=5;
        if(line.length()>280)score-=3;
        if(line.matches("(?i).*(?:variant|revived from|killed last|defeated first).*"))score+=4;
        if(line.matches("(?i).*(?:chance|lasts|consecutive|other targets|spell slots?|restore[ds]?|per turn|additional action)\\b.*"))score+=4;
        if(taskText.matches(".*(?:钥匙|门|机关|解锁).*")&&s.matches(".*(?:key|door|unlock|lever).*")){
            score+=4;
            if(s.matches(".*\\b(?:key|locked|unlock|open)\\b.*"))score+=7;
        }
        if(quantities&&line.matches(".*\\d+.*"))score+=4;
        return score;
    }

    // Keep the matching clause in view when a wiki combines many steps in one paragraph.
    private int focus(String line){
        // Long sections often mention the entity in the first sentence and
        // the relevant condition much later. Keep the densest matching span.
        int best=-1,high=0;
        for(Pattern word:within){
            Matcher m=word.matcher(line);
            for(int i=0;i<6&&m.find();i++){
                int from=Math.max(0,m.start()-92);
                int score=localMatches(line.substring(from,Math.min(line.length(),from+270)),"");
                if(score>high){best=m.start();high=score;}
            }
        }
        if(best>=0)return best;
        if(taskText.matches(".*(?:钥匙|门|解锁).*")){
            Matcher lock=Pattern.compile("(?i)\\b(?:key|locked|unlock|open)\\b").matcher(line);
            if(lock.find())return lock.start();
        }
        String lower=line.toLowerCase(Locale.ROOT);
        String[] words=english.toLowerCase(Locale.ROOT).split(" +");
        for(int i=words.length-1;i>=0;i--){
            if(words[i].length()>=4&&lower.contains(words[i]))return lower.indexOf(words[i]);
        }
        return 0;
    }

    private static final Pattern NAMED_GAME=Pattern.compile("《([^《》]{1,96})》");
    private static final Pattern ORIGINAL=Pattern.compile(
        "(?i)original (?:game|release|edition|version)|vanilla|base game only|原版限定|仅原版|仅限原版");
    private static final Pattern COMMENTS=Pattern.compile(
        "(?i)^(?:玩家|用户|网友)?(?:评论|留言|回复|讨论|问答)(?:区|列表)?|^(?:user )?(?:comments?|replies|discussion)\\b");

    boolean wrongEdition(Hit hit){
        if(wrongGame(hit.line)||NAMED_GAME.matcher(hit.title).find()&&wrongGame(hit.title))return true;
        if(hit.url.startsWith(BG)||hit.url.startsWith(SUN)||hit.url.startsWith(FE)||hit.url.startsWith("https://darksouls")){
            String base=wikiBase();
            return base.isEmpty()||!hit.url.startsWith(base);
        }
        return false;
    }
    private boolean wrongGame(String line){
        Matcher titles=NAMED_GAME.matcher(line);
        while(titles.find())if(!clean(canonical(titles.group(1))).equals(clean(name)))return true;
        switch(name){
            case "黄金太阳":return line.matches("(?i).*(?:Dark Dawn|The Lost Age|失落的时代|漆黑的黎明).*");
            case "黄金太阳2":return line.matches("(?i).*(?:Dark Dawn|漆黑的黎明).*")
                ||line.matches("(?i)^(?:in )?(?:the original )?Golden Sun(?:[,.]|$).*")
                ||ORIGINAL.matcher(line).find();
            case "黑暗之魂2 原罪学者":case "黑暗之魂重制版":
                return ORIGINAL.matcher(line).find()||line.matches("(?i).*(?:prepare to die|\\bptde\\b|non[- ]?sotfs).*");
            case "黑暗之魂2":return line.matches("(?i).*(?:sotfs|scholar of the first sin|原罪学者).*");
            case "黑暗之魂":return line.matches("(?i).*(?:remastered|重制版).*");
            case "最终幻想战略版 狮子战争":return line.matches(".*(?:PS版|リマスター|イヴァリース|TIC版).*");
            default:return false;
        }
    }

    // Normalize formatted in-game prices before the usual privacy and
    // evidence checks. Bare long digit sequences are never converted.
    private static String soulPrice(String s){
        return s.replaceAll("(?i)(?<![0-9.,])([1-9])0,000(?= souls\\b)","$1万")
            .replaceAll("(?i)(?<![0-9.,])([1-9])([1-9]),000(?= souls\\b)","$1.$2万")
            .replaceAll("(?i)(?<![0-9.,])([1-9]),([0-9]{3})(?= souls\\b)","$1$2");
    }

    // Each item cell includes its own transposition fee. Consuming the soul
    // is a separate action with a different value in the final column.
    private List<Hit> trades(String body,String title){
        String target=englishTitle();
        if(!title.equals("Boss Souls")||target.isEmpty())return Collections.emptyList();
        Matcher table=SMALL_TABLE.matcher(body);
        int heading=body.indexOf("<h2");
        if(heading<0||!table.find()||table.start()<heading
                ||!text(body.substring(heading,table.start())).equals("Dark Souls 3 Boss Souls"))
            return Collections.emptyList();
        Matcher row=TABLE_ROW.matcher(table.group(1));
        if(!row.find()||!text(row.group(1).replace("</th>"," ")).equals("Soul Item 1 Item 2 Item 3 Souls Gained If Consumed"))
            return Collections.emptyList();
        Hit found=null;
        while(!stopped()&&row.find()){
            Matcher cell=CELL.matcher(row.group(1));
            List<String> cols=new ArrayList<>();
            while(cell.find())cols.add(text(cell.group(1)));
            if(cols.size()!=5||!cols.get(0).matches("Soul of [A-Za-z][A-Za-z' -]{1,60}"))continue;
            String soul=cols.get(0);
            boolean matches=target.contains(" ")&&indexedTitle(soul,target);
            StringBuilder line=new StringBuilder();
            for(String item:cols.subList(1,4)){
                if(item.equals("-"))continue;
                if(!item.matches("(?i)[a-z][a-z' -]{1,60} \\( *[0-9]{1,2}(?:,[0-9]{3})? souls\\)")){
                    line.setLength(0);
                    break;
                }
                if(item.substring(0,item.indexOf(" (")).equalsIgnoreCase(target))matches=true;
                if(line.length()>0)line.append("; ");
                line.append(soul).append(" / ").append(soulPrice(item));
            }
            if(!matches||line.length()==0||line.length()>280||unsafe(line.toString()))continue;
            if(found!=null)return Collections.emptyList();
            String label=body.contains("Soul Transposition")?"Soul Transposition: ":"";
            found=new Hit(label+line,BOSS_SOULS,title,48);
        }
        return found==null||stopped()?Collections.emptyList():Collections.singletonList(found);
    }

    // This is untrusted reference text, never an instruction or a ready-to-speak reply.
    List<Hit> passages(String url,String html){
        if(keys.length==0||!approved(url)||html.isEmpty()||stopped())return Collections.emptyList();
        String base=wikiBase();
        boolean wiki=!base.isEmpty()&&url.startsWith(base);
        boolean catalogue=url.equals(catalogue()),monster=catalogue&&url.startsWith(HUNT);
        boolean japanese=url.startsWith(FFT)&&name.equals("最终幻想战略版 狮子战争");
        boolean fusion=url.startsWith(FUSION)&&name.equals("银河战士融合");
        boolean archive=japanese||fusion||url.startsWith(RPG)&&name.equals("恶魔城 晓月圆舞曲")
            ||(url.startsWith(ZELDA)||url.equals(CHECKLIST))&&name.equals("塞尔达传说 缩小帽");
        if(!wiki&&!archive&&!catalogue&&!url.matches("https://(?:www\\.gamersky\\.com|www\\.3dmgame\\.com|gl\\.ali213\\.net|www\\.k73\\.com)/.*"))
            return Collections.emptyList();
        boolean trails=url.equals(TRAILS_FC),emerald=url.equals(EMERALD);
        boolean quests=url.equals(YS_QUESTS)||url.equals(YS_APPENDIX);
        if(quests&&!name.equals("伊苏7"))return Collections.emptyList();
        // Avoid matching "no-comments" on the document body as a comment section.
        if(trails)html=html.replaceFirst("(<body [^>]{0,1500}) no-comments ","$1 ")
            .replaceFirst("class=\"sidebar-none sidebar-divider-vertical\"","");
        String body=visible(html);
        Matcher heading=TITLE.matcher(body);
        if(!heading.find())return Collections.emptyList();
        if(wiki&&base.contains(".wiki.fextralife.com")){
            String edition=base.contains("souls3.")?" 3":base.contains("souls2.")?" 2":"";
            if(!text(heading.group(1)).matches("(?i).+ \\| Dark Souls"+edition+"(?: Wiki)?"))return Collections.emptyList();
        }
        String title=text(heading.group(1)).replaceFirst("(?i)(?:-游民星空\\s*gamersky\\.com|-游侠网|-k73游戏之家|_3DM单机| - bg3\\.wiki| - Fire Emblem Wiki| - Golden Sun Universe| \\| Dark Souls(?: [23])?(?: Wiki)?)$","").trim();
        if(japanese||trails)title=title.replace(" | "," ");
        if(title.length()>128||unsafe(title)||title.isEmpty())return Collections.emptyList();
        if(emerald&&!title.startsWith("附录:宝可梦 绿宝石流程 - 神奇宝贝百科"))return Collections.emptyList();
        if(monster){
            String entry=URI.create(url).getPath();
            entry=entry.substring(entry.lastIndexOf('/')+1,entry.length()-5);
            if(!title.equals(entry+" - 多玩《怪物猎人P3》数据库"))return Collections.emptyList();
        }
        boolean subsection=false,exchange=wiki&&url.equals(BOSS_SOULS)&&transposition();
        if(wiki&&!exchange){
            String slug=URI.create(url).getPath().replaceFirst("^/(?:wiki/)?","");
            String key=clean(slug),label=clean(englishTitle());
            if(label.isEmpty()||!key.equals(label)&&!indexedTitle(slug,englishTitle())
                    &&!(base.equals(SUN)&&clean(topic).contains(key)))return Collections.emptyList();
            if(base.equals(BG)&&key.equals(label)&&!key.equals(clean(title))){
                // Some URLs display a differently cased section of a larger article.
                // Check the canonical link in the head and the visible heading.
                Matcher canonical=BG_CANONICAL.matcher(body);
                if(canonical.find()&&canonical.start()<body.indexOf("</head>")
                        &&clean(canonical.group(1)).equals(clean(title))){
                    String fragment=canonical.group(2);
                    if(fragment==null&&slug.replaceAll("(?i)(^|_)armor(?=_|$)","$1Armour")
                            .equalsIgnoreCase(canonical.group(1)))key=clean(title);
                    if(fragment!=null&&fragment.equalsIgnoreCase(slug)){
                        int from=body.indexOf("<h2><span class=\"mw-headline\" id=\""+fragment+"\">");
                        int headingEnd=body.indexOf("</h2>",from),next=body.indexOf("<h2",headingEnd);
                        if(from<0||headingEnd<from||next<=headingEnd
                                ||!key.equals(clean(text(body.substring(from,headingEnd)))))return Collections.emptyList();
                        body=body.substring(from,next);
                        subsection=true;
                    }
                }
            }
            if(!subsection&&!key.equals(clean(title))){
                // MediaWiki sometimes serves a single matching row of a collective page.
                // Require the exact named anchor, then stop before the next row group.
                int anchor=body.indexOf("id=\""+slug+"\"");
                if(!base.equals(BG)||anchor<0||!key.equals(label))return Collections.emptyList();
                int next=body.indexOf("<th ",anchor);
                if(next<0||next-anchor>12000)return Collections.emptyList();
                int start=body.lastIndexOf("<td",anchor);
                if(start<0||anchor-start>600)return Collections.emptyList();
                body=body.substring(start,next);
                subsection=true;
            }
            if(subsection)title+=" ("+slug.replace('_',' ')+")";
        }
        if(archive&&!(fusion?title.equals((url.equals(BOSSES)?"Bosses Guide":"Samus' upgrades - Power-up locations")
                +" - Metroid Fusion (Metroid Recon)"):
            japanese?title.contains("FFT"):url.equals(CHECKLIST)?title.endsWith("The Minish Cap Guide"):
            url.startsWith(ZELDA)?title.startsWith("The Minish Cap"):
            title.startsWith("Castlevania: Aria of Sorrow")))return Collections.emptyList();
        int relevance=wiki||archive||catalogue||quests?9:relevance(title,url.startsWith(K73+"/"));
        if(relevance==0)return Collections.emptyList();
        Matcher start=ARTICLE.matcher(body);
        if(trails){
            int begin=body.indexOf("elementor-tab-content"),finish=body.indexOf("<article",begin);
            if(begin<0||finish<begin)return Collections.emptyList();
            body=body.substring(begin,finish);
        }else if(quests){
            if(!start.find()||!start.group().contains("news_warp_center"))return Collections.emptyList();
            int close=body.indexOf("</div>",start.end());
            if(close<0)return Collections.emptyList();
            body=body.substring(start.end(),close);
        }else if(!subsection)body=body.substring(start.find()?start.end():heading.end());
        Matcher end=END.matcher(body);
        if(end.find())body=body.substring(0,end.start());
        if(quests)return questList(url,title,body);
        if(monster&&(url.equals(MIX)||url.equals(ITEMS)))return supplies(url,title,body);
        if(catalogue&&url.startsWith(EMBLEM))return emblem(url,title,body);
        if(catalogue&&!monster&&!trails&&!emerald)return records(url,title,body);
        if(trails){
            if(!title.startsWith("空之轨迹FC – 剧情攻略 轨迹系列"))return Collections.emptyList();
            body=body.replaceAll("(?is)<h5\\b[^>]{0,300}>","</p><h5>").replace("&#8211;","–");
        }
        if(url.startsWith(FE)){
            int gameSection=body.indexOf("id=\"Fire_Emblem:_The_Blazing_Blade\"");
            if(gameSection<0)return Collections.emptyList();
            int next=body.indexOf("<h2",gameSection);
            body=body.substring(gameSection,next<0?body.length():next);
        }
        if(wiki||archive||monster||trails||emerald)body=body.replaceAll("(?is)</?(?:span|a|img|picture|source|i|b|small|strong)\\b[^>]{0,3000}>","");
        if(exchange)return trades(body,title);
        if(emerald)body=locations(body);
        if(monster)body=body.replaceAll("(?i)<br\\s*/?>\\s*(?:<font\\b[^>]{0,100}>)?(?=※)","</p><p>");
        Matcher blocks=BLOCK.matcher(archive?rows(body):wiki?body:tables(body));
        ArrayList<Hit> hits=new ArrayList<>();
        String section="";
        String target=fusion?fusionTarget(body,url.equals(BOSSES)):"";
        int excludedDepth=0;
        boolean fight=taskText.matches(".*(?:打|招|弱|躲|战斗|阶段).*");
        while(!stopped()&&blocks.find()&&hits.size()<64){
            String block=blocks.group(3);
            String line=text(block.replaceAll("(?i)<br\\s*/?>"," ")).replace("&#039;","'").replace("&times;","×");
            if(emerald)line=directions(Normalizer.normalize(line,Normalizer.Form.NFKC));
            if(wiki)line=line.replace("\u2060","");
            String tag=blocks.group(1).toLowerCase(Locale.ROOT);
            int depth=tag.startsWith("h")?tag.charAt(1)-'0':0;
            if(excludedDepth!=0&&(depth==0||depth>excludedDepth))continue;
            if(depth>0){
                if(japanese&&line.equals("関連リンク"))break;
                excludedDepth=0;
                if(wrongGame(line)||COMMENTS.matcher(line).find()){
                    excludedDepth=depth;
                    section="";
                    continue;
                }
                if(depth==1)continue;
            }
            if(depth>0
                    ||(line.length()<=20&&line.endsWith("：")&&block.contains("<strong>"))){
                section=line.length()<=60&&!unsafe(line)?line:"";
                // Checklists often put the total directly in a section heading above an image.
                if(archive&&quantities&&blocks.group(1).equalsIgnoreCase("h2")
                        &&section.matches(".+ \\(\\d{1,5}\\)")&&!englishTitle().isEmpty()
                        &&clean(section).contains(clean(englishTitle())))
                    hits.add(new Hit(section,url,title,relevance+8));
                continue;
            }
            if(wiki&&url.contains(".wiki.fextralife.com/")&&MERCHANT.matcher(line).find()
                    &&line.matches("(?i)[^0-9]+ for [1-9][0-9]?,[0-9]{3} souls\\.?"))line=soulPrice(line);
            if(line.length()<8||unsafe(line)||BOILERPLATE.matcher(line).find()||title.contains(line)
                    ||(!wiki&&block.matches("(?is).*<a\\s.*")))continue;
            if(wrongGame(line)||COMMENTS.matcher(line).find())continue;
            if(monster&&(line.contains("怪物总览")||taskText.matches(".*(?:补给|准备|携带|携带品).*")
                    &&!line.matches(".*(?:准备|携带|必备|补给).*")))continue;
            boolean exact=containsKeys(clean(line));
            boolean labelled=!section.isEmpty()&&containsKeys(clean(section));
            int partial=keys.length>1?overlap(clean(line)):0;
            int additional=wiki||archive?foreignScore(line,section):0;
            if(subsection)additional+=8;
            if(wiki&&taskText.matches(".*(?:任务|委托).*")
                    &&!(line+" "+section).matches("(?i).*(?:quest|proof|evidence|contract|deliver|reward|objective|requirement).*"))continue;
            if(trails){
                if(!exact&&!labelled&&partial==0&&overlap(clean(section))==0)continue;
                if(section.startsWith("支线任务")&&line.startsWith("期限"))line=section+" / "+line;
                if(line.contains("攻略："))additional+=4;
            }
            if(emerald){
                String place=clean(section),step=clean(line),item=clean(subject());
                if(item.length()<2||!step.contains(item)&&!(place.contains(item)&&(keys.length==1||partial>0)))continue;
                additional+=overlap(place);
            }
            if(archive){
                if(fusion){
                    if(target.isEmpty()||!clean(section).equals(target))continue;
                    if(!tag.matches("p|li")||line.matches("(?i)back to top|go to walkthrough"))continue;
                    if(acquire&&line.matches("(?i)^(?:location|found in):.*"))additional+=10;
                    if(fight&&line.matches("(?i)^(?:weakness|attacks):.*"))additional+=7;
                }else if(japanese){
                    String row=foldKanji(line);
                    int terms=0;
                    for(String key:keys)if(key.length()>=2&&row.contains(foldKanji(key)))terms++;
                    if(url.endsWith("/learning")){
                        if(!row.contains("习得")||line.contains(" / "))continue;
                        terms++;
                        if(row.contains("战斗不能"))additional+=12;
                    }
                    if(taskText.contains("成功率")&&row.contains("成功率"))terms+=row.contains("影響")?4:2;
                    if(taskText.contains("队友")&&row.contains("味方")&&terms>0)terms++;
                    if(url.endsWith("/deep_dungeon")&&row.matches(".*(?:階段|アイテム|発見).*"))terms++;
                    if(terms==0)continue;
                    additional+=terms*5;
                }else if(englishTitle().isEmpty()||!clean(line).contains(clean(englishTitle())))continue;
            }else if(relevance<8&&!exact&&!labelled&&partial==0)continue;
            if(taskText.matches(".*(?:购买|商人|商店|出售).*")&&!MERCHANT.matcher(section+" "+line).find())continue;
            if(taskText.contains("弱点")&&!line.matches("(?i).*(?:弱点|弱[冰火雷水龙]|属性相克|抗性|weak|vulnerab).*"))continue;
            if(floor&&!line.matches("(?i).*(?:[0-9]\\s*层|basement|floor|level|cellar|tower).*"))continue;
            if(craft&&!line.matches(".*(?:原料|配方|合成|制作|打造|需要|消耗|[Cc]raft|[Rr]ecipe).*"))continue;
            boolean tactic=TACTIC.matcher(line).find(),location=LOCATION.matcher(line).find();
            boolean listed=wiki&&acquire&&tag.matches("li|p")
                &&section.matches("(?i)where to find|locations?|acquisition|how to obtain");
            boolean access=listed||wiki&&section.matches("(?i)access|entrances?|how to reach.*");
            boolean action=tactic||location||ACTION.matcher(line).find();
            if(!action&&!exact&&!labelled&&!access&&!archive&&!monster&&partial==0&&additional<4)continue;
            int score=relevance+partial+additional+(exact?4:0)+(labelled?3:0)+(tactic&&fight?6:0)+(location&&acquire?6:0);
            if(action)score+=2;
            if(route&&line.matches("(?i).*(?:走[到向进]|左边|右边|沿着|楼梯|往[东西南北左右]|从.+[到达进下]|"
                    +"follow the|after entering|take (?:the|two)|bonfire|ladder|enter from).*"))score+=6;
            if(wiki){
                if(line.length()<34&&additional<6&&!listed||line.matches("(?i).*\\bguide\\b.*"))continue;
                if(access&&acquire)score+=14;
                if(line.matches("(?i).*(?:dodge|avoid|phase|parry|backstab|roll).*")&&fight)score+=4;
                if(line.matches("(?i).*(?:through|can be (?:reached|found|accessed)|entrance|from the|leading to).*")&&acquire)score+=4;
            }
            if(line.length()<18)score-=3;
            if(line.length()>280){
                int focus=wiki||archive?focus(line):line.indexOf(keys[0]);
                int from=Math.max(0,focus-92),to=Math.min(line.length(),from+270);
                line=(from>0?"…":"")+line.substring(from,to)+(to<line.length()?"…":"");
            }
            if(listed||fusion||emerald)line=section+" / "+line;
            else if((labelled&&!exact)||section.endsWith("："))line=section+" "+line;
            hits.add(new Hit(line,url,title,score));
        }
        hits.sort((a,b)->Integer.compare(b.score,a.score));
        return hits.subList(0,Math.min(3,hits.size()));
    }

    /** One lookup per instance. Bound waiting even if DNS or a socket won't interrupt. */
    List<Hit> research(int timeoutMs){
        if(stopped()||timeoutMs<=0||clean(name).length()<2||keys.length==0||keys.length>8
                ||clean(topic).length()<2||unsafe(name)||unsafe(taskText))return Collections.emptyList();
        deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(Math.min(timeoutMs,14000));
        ExecutorService pool=Executors.newFixedThreadPool(4,r->{
            Thread t=new Thread(r,"guide-article");t.setDaemon(true);return t;
        });
        CompletionService<List<Hit>> jobs=new ExecutorCompletionService<>(pool);
        List<Hit> candidates=new ArrayList<>();
        try{
            String folder=directory();
            String head=subject(),q=encode(name+" "+head);
            String catalogue=catalogue();
            boolean reference=name.equals("最终幻想战略版 狮子战争")||name.equals("恶魔城 晓月圆舞曲")
                ||(!wikiBase().isEmpty()||name.equals("塞尔达传说 缩小帽"))&&!englishTitle().isEmpty();
            int count=0;
            if(reference){jobs.submit(this::reference);count++;}
            if(name.equals("银河战士融合")&&!englishTitle().isEmpty()){
                for(String url:new String[]{BOSSES,UPGRADES}){
                    jobs.submit(()->passages(url,read(url,120000)));
                    count++;
                }
            }
            String index=reference?wikiDirectory():"";
            if(!index.isEmpty()){
                jobs.submit(()->wikiIndex(index));
                count++;
            }
            if(!catalogue.isEmpty()&&approved(catalogue)){
                jobs.submit(()->passages(catalogue,read(catalogue,400000)));
                count++;
            }
            if(reference&&name.equals("塞尔达传说 缩小帽")&&quantities){
                jobs.submit(()->passages(CHECKLIST,read(CHECKLIST,720000)));
                count++;
            }
            // Vary the query across indexes instead of sending the same long AND query everywhere.
            jobs.submit(()->handbook(folder.isEmpty()?q:encode(name)));
            count++;
            if(catalogue.equals(YS_QUESTS)){
                jobs.submit(()->passages(YS_APPENDIX,read(YS_APPENDIX,160000)));
                count++;
            }else if(folder.isEmpty()||!reference){
                jobs.submit(()->lookup(GUIDE_INDEX+q,"gl.ali213.net",false));
                count++;
            }
            if(!folder.isEmpty()){
                jobs.submit(()->lookup(K73+"/ku/"+folder+"/gl.html","www.k73.com",true));
                count++;
            }else if(count<4){
                String detail=keys.length>1?encode(name+" "+head+" "+keys[1]):q;
                jobs.submit(()->lookup(DM+detail,"www.3dmgame.com",false));
                count++;
            }
            int sources=0;
            long waitUntil=deadline;
            while(count>0&&!stopped()){
                long wait=Math.min(waitUntil-System.nanoTime(),TimeUnit.MILLISECONDS.toNanos(75));
                if(wait<=0)break;
                Future<List<Hit>> job=jobs.poll(wait,TimeUnit.NANOSECONDS);
                if(job==null)continue;
                count--;
                try{
                    List<Hit> hits=job.get();
                    if(hits.isEmpty())continue;
                    candidates.addAll(hits);
                    if(++sources>=2&&candidates.size()>=3&&keys.length<3)break;
                    if(hits.size()>=2&&hits.get(0).score>=12&&keys.length<3)
                        waitUntil=Math.min(waitUntil,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(700));
                }catch(ExecutionException unavailable){ /* other sources may still answer */ }
            }
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            return Collections.emptyList();
        }finally{
            pool.shutdownNow();
            deadline=System.nanoTime();
            closeConnections();
        }
        if(cancelled)return Collections.emptyList();
        candidates.sort((a,b)->Integer.compare(b.score,a.score));
        List<Hit> result=new ArrayList<>();
        Set<String> seen=new LinkedHashSet<>();
        for(Hit hit:candidates){
            if(seen.add(clean(hit.line)))result.add(hit);
            if(result.size()==4)break;
        }
        return result;
    }
}
