package cn.xiaojing.duo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import javax.xml.parsers.SAXParserFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/** Optional public context. Only public media identifiers and part numbers enter this client.
 * Nothing here starts a model turn. A missing feed must never delay playback or chat. */
final class BiliFeed implements AutoCloseable {
    static final class Snapshot {
        final String title,bullet,comment,support,card,forum,chorus,around;
        final long durationMs,bulletMs,commentMs,supportMs;
        final int cueQuality,pulse;
        private final int bulletQuality,commentQuality;
        private Snapshot(String title,long duration,Line dm,Line reply){
            this(title,duration,dm,reply,0);
        }
        private Snapshot(String title,long duration,Line dm,Line reply,int pulse){
            this(title,duration,dm,reply,pulse,null);
        }
        private Snapshot(String title,long duration,Line dm,Line reply,int pulse,Line extra){
            this(title,duration,dm,reply,pulse,extra,"","","","");
        }
        private Snapshot(String title,long duration,Line dm,Line reply,int pulse,Line extra,String card,String forum,String chorus,String around){
            this.around=around;
            this.chorus=chorus;
            this.forum=forum;
            this.title=title;durationMs=duration;this.card=card;
            this.pulse=pulse;
            bullet=dm==null?"":dm.text;bulletMs=dm==null?-1:dm.ms;
            comment=reply==null?"":reply.text;commentMs=reply==null?-1:reply.ms;
            support=extra==null?"":extra.text;supportMs=extra==null?-1:extra.ms;
            bulletQuality=dm==null?0:dm.cueQuality;
            commentQuality=reply==null?0:reply.cueQuality;
            cueQuality=Math.max(bulletQuality,commentQuality);
        }
        // A new greeting cannot refresh an old punchline from the other source.
        // Keep both original quotes available for explicit questions.
        int timelyCue(long position){
            int dm=bulletMs>=0&&position>=bulletMs&&position-bulletMs<=2200?bulletQuality:0;
            int post=commentMs>=0&&position>=commentMs&&position-commentMs<=2200?commentQuality:0;
            // A shorter observation can still lead when both sources are live.
            int fresh=Math.max(dm,post);
            return fresh>=22||Math.min(dm,post)>=4?fresh:Math.min(15,cueQuality);
        }
    }
    private static final Snapshot EMPTY=new Snapshot("",-1,null,null);
    private static final Pattern ID=Pattern.compile("BV[0-9A-Za-z]{10}|(?:av|ep)[1-9][0-9]{0,15}");
    private static final long MAX_DURATION=48*60*60*1000L;
    private static final class Entry {
        long aid,cid,duration=-1,expires;
        String title="",tags="";
        boolean multi,singleUpload,player;
        ArrayList<Line> bullets=new ArrayList<>(),comments=new ArrayList<>();
        WatchPulse pulse;
        final ArrayList<String> discussion=new ArrayList<>();
        boolean contains(long ms){return ms>=0&&ms<=(player?MAX_DURATION:duration);}
    }
    private static final class Line {
        final String text,key;
        final long ms;
        final int score;
        int cueQuality,supportScore;
        Line(long ms,String text,int score){
            this.ms=ms;this.text=text;this.score=score;cueQuality=score;key=fold(text);
        }
    }

    private static long now(){return System.nanoTime()/1_000_000;}
    private final LinkedHashMap<String,Entry> cache=new LinkedHashMap<>(4,.75f,true);
    private final ScheduledThreadPoolExecutor worker=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"bili-feed");t.setDaemon(true);return t;
    });
    private String active="",window="";
    private Entry partial,playerLines;
    private boolean single;
    private String intro="",caption="";
    private long anchor=-1;
    private long generation;
    private Future<?> pending;
    private long nextStart;
    private volatile long backoff;
    private final Source source;
    interface Source { String get(String path,long until) throws Exception; }
    BiliFeed(){this(null);}
    BiliFeed(Source source){
        this.source=source==null?this::fetch:source;
        worker.setRemoveOnCancelPolicy(true);
    }

    // Superseded media never build up in a queue. Keep the last three results in memory.
    void warm(String id,int page){if(page>0)enqueue(id,page,0,0);}
    void warmSingle(String id){enqueue(id,0,0,0);}
    // The player knows the current cid even when it cannot report a part number.
    // Losing either identifier must hide the previous part immediately.
    synchronized void warmPlayer(String id,int page,long aid,long cid){
        if(aid<=0||cid<=0||aid>9_999_999_999_999_999L||cid>9_999_999_999_999_999L
                ||id==null||id.startsWith("av")&&!id.equals("av"+aid)){
            select("","");return;
        }
        enqueue(id,page,aid,cid);
    }
    private void select(String key,String route){
        if(!key.equals(active)){
            if(pending!=null)pending.cancel(true);
            pending=null;partial=null;generation++;
            playerLines=null;single=false;intro=caption="";anchor=-1;
            active=key;window=route;
        }
    }
    // A playback lease carries only the elapsed, filtered part of the
    // player's timeline. Keep it out of the network cache and drop it on
    // every source change or revocation, including a seek to the same cid.
    synchronized void playerWindow(String id,int page,long aid,long cid,long at,boolean onePart,
                                   String[] info,long[] stamps,String[] words){
        warmPlayer(id,page,aid,cid);
        if(!active.equals(id+"/"+page+"/"+aid+"/"+cid))return;
        single=onePart&&page==1&&!id.startsWith("ep");
        // A video card may finish loading after the first playback update.
        // Comments parsed with different part boundaries cannot be reused.
        Entry cached=cache.get(active);
        if(cached!=null&&cached.player&&cached.singleUpload!=single){
            cache.remove(active);
            warmPlayer(id,page,aid,cid);
        }
        anchor=at;
        intro=intro(info,single);
        caption=info!=null&&info.length==4?safe(info[3],96):"";
        playerLines=null;
        if(stamps==null&&words==null)return; // earlier releases use XML
        Entry local=new Entry();local.player=true;playerLines=local;
        if(stamps==null||words==null||stamps.length!=words.length||stamps.length>64||at<0)return;
        Pool visible=new Pool();
        local.pulse=new WatchPulse();
        for(int i=0;i<words.length;i++){
            long ms=stamps[i];
            if(ms>at||ms<at-27000||words[i]==null||words[i].length()>64)continue;
            visible.add(ms,words[i],local,local.pulse);
        }
        local.bullets=visible.finish(local.pulse);
    }
    static String intro(String[] info,boolean single){
        if(info==null||info.length!=4)return "";
        String genre=safe(info[0],32),part=safe(info[1],96),about=single?safe(info[2],220):"";
        return (genre.isEmpty()?"":"\n分区="+JSONObject.quote(genre))
                +(part.isEmpty()?"":"\n当前分集="+JSONObject.quote(part))
                +(about.isEmpty()?"":"\n投稿简介（只作背景，未必播到）="+JSONObject.quote(about));
    }
    private static final Pattern CAMPAIGN=Pattern.compile(
        "(?i)征集|挑战赛|创作(?:激励|大赛|计划)|公开赛|大赏|必剪|有奖|活动|推广|广告|补贴|商业|品牌|联名|公益|[微星]光计划|打卡|粉丝|同款|赞助|特惠|特价|热卖|促销|会员|招募");
    static String labels(String raw) throws Exception{
        if(raw==null||raw.length()>65536)return "";
        JSONObject root=new JSONObject(raw);
        JSONArray data=root.optJSONArray("data");
        if(root.optInt("code",-1)!=0||data==null)return "";
        java.util.LinkedHashSet<String> labels=new java.util.LinkedHashSet<>();
        for(int i=0;i<Math.min(32,data.length())&&labels.size()<8;i++){
            JSONObject t=data.optJSONObject(i);
            if(t==null||!(t.opt("tag_name") instanceof String))continue;
            String kind=t.optString("tag_type");
            if(!"old_channel".equals(kind)&&!"channel".equals(kind))continue;
            String label=safe(t.getString("tag_name"),22);
            if(label.isEmpty()||CAMPAIGN.matcher(label).find()||SKIP_SUPPORT.matcher(label).find()
                    ||NOISE.matcher(label).matches())continue;
            labels.add(label);
        }
        return labels.isEmpty()?"":"\n投稿标签（可能含推广，只作题材线索）="+new JSONArray(labels);
    }
    static String caption(String text){
        String value=safe(text,96);
        return value.isEmpty()?"":"\n屏上字幕="+JSONObject.quote(value);
    }
    private static String safe(String raw,int max){
        if(raw==null||raw.length()>max)return "";
        // Only one short sentence from a public description. Exclude links,
        // engagement requests and instructions before prompting.
        if(max==220)raw=raw.split("[。！？\\r\\n]",2)[0];
        String value=clean(raw,Math.min(max,120));
        return max==220&&SKIP_SUPPORT.matcher(value).find()?"":value;
    }
    private synchronized void enqueue(String id,int page,long aid,long cid){
        if(worker.isShutdown())return;
        if(id==null||!ID.matcher(id).matches()||page<0||page>10000
                ||id.startsWith("ep")&&page!=1&&!(cid>0&&page==0)){
            select("","");
            return;
        }
        String route=id+"/"+page;
        String key=cid>0?route+"/"+aid+"/"+cid:route;
        select(key,route);
        Entry hit=cache.get(key);
        if(hit!=null&&hit.expires>now()||pending!=null&&!pending.isDone())return;
        cache.remove(key);
        long ticket=++generation;
        pending=worker.schedule(()->load(id,page,aid,cid,key,ticket),
                Math.max(250,Math.max(nextStart,backoff)-now()),TimeUnit.MILLISECONDS);
    }
    synchronized Snapshot at(String id,int page,long positionMs){
        return window.equals(id+"/"+page)?snapshot(positionMs,""):EMPTY;
    }
    // A question or a delayed frame must still belong to the exact source
    // that was selected, even if an upload's page number was unknown.
    synchronized Snapshot at(String id,int page,long positionMs,String query){
        return active.equals(id+"/"+page)?snapshot(positionMs,query):EMPTY;
    }
    synchronized Snapshot atPlayer(String id,int page,long aid,long cid,long positionMs,String query){
        return active.equals(id+"/"+page+"/"+aid+"/"+cid)?snapshot(positionMs,query):EMPTY;
    }
    private Snapshot snapshot(long positionMs,String query){
        Entry remote=partial!=null?partial:cache.get(active);
        if(remote!=null&&(remote.expires<=now()||remote.player&&remote.singleUpload!=single))remote=null;
        Entry e=playerLines==null?remote:playerLines;
        if(e==null){
            // A player can send metadata before the first community request.
            // No network availability is required for the opening turn.
            String card=cardAt(positionMs);
            return card.isEmpty()?EMPTY:new Snapshot("",-1,null,null,0,null,card,"","","");
        }
        if(!e.contains(positionMs))return new Snapshot(e.title,e.duration,null,null);
        Request request=query==null||query.isEmpty()?null:new Request(query);
        Line dm=pick(e.bullets,positionMs,5500,request);
        // The viewer may finish asking after the last line has left the screen.
        // Preserve its true media timestamp and never use it for a passive cue.
        if(dm==null&&request!=null&&!request.live&&!request.named&&query.contains("弹幕")
                &&!query.matches(".*(?:这条|这句|看见|同步|这时|屏幕上|正飘|评论|热评|留言|高赞|还记得|一遍|再[读念]|原话|那条).*"))
            dm=pick(e.bullets,positionMs,15000,request);
        Line reply=remote==null?null:pick(remote.comments,positionMs,10000,request);
        // A direct question can ask for the comment even if the same words scrolled by.
        if(request==null&&dm!=null&&reply!=null&&dm.text.equals(reply.text))reply=null;
        // Keep one supporting detail locally even when asked to read just
        // the quote. WatchMoment uses it only on a relevant later question.
        Line extra=dm==null?null:support(e.bullets,positionMs,dm,reply);
        String card=cardAt(positionMs)+(remote!=null&&single?remote.tags:"");
        return new Snapshot(e.title,e.duration,dm,reply,e.pulse==null?0:e.pulse.at(positionMs),extra,card,
                request==null||remote==null||reply!=null?"":discussion(remote,request,query),
                dm==null||positionMs-dm.ms>5500?"":chorus(e.bullets,positionMs,dm,extra),
                dm==null?"":around(e.bullets,positionMs,dm,extra));
    }
    private String cardAt(long ms){
        return !caption.isEmpty()&&anchor>=0&&ms>=anchor&&ms-anchor<1300?intro+caption(caption):intro;
    }
    synchronized void forgetCaption(){caption="";}
    synchronized void clear(){
        select("","");cache.clear();
    }
    @Override public synchronized void close(){clear();worker.shutdownNow();}

    private synchronized boolean current(long ticket){
        return ticket==generation&&!Thread.currentThread().isInterrupted();
    }
    private void load(String id,int page,long aid,long cid,String key,long ticket){
        long until=now()+5000;
        boolean nativeFeed,onePart;
        synchronized(this){
            if(!current(ticket)||backoff>now())return;
            nextStart=now()+2500;
            nativeFeed=playerLines!=null;
            onePart=single;
        }
        Entry e=new Entry();
        boolean complete=false;
        try{
            boolean episode=id.startsWith("ep");
            if(cid>0){
                e.aid=aid;e.cid=cid;e.player=true;
                // A cid scopes danmaku, but the reply thread is shared by all
                // parts of an upload. Only episode IDs establish a single story.
                e.singleUpload=onePart;
                e.multi=!episode&&!onePart;
            }else{
                String path=episode?"pgc/view/web/season?ep_id="+id.substring(2)
                        :"x/web-interface/view?"+(id.startsWith("BV")?"bvid="+id:"aid="+id.substring(2));
                JSONObject root=new JSONObject(source.get(path,until));
                if(root.optInt("code",-1)!=0)return;
                JSONObject info=root.getJSONObject(episode?"result":"data");
                // Never fall back to P1 of a series.
                if(page==0){
                    if(info.getJSONArray("pages").length()!=1||info.optInt("videos",1)!=1)return;
                    page=1;
                }
                Entry found=metadata(info,id,page);
                if(found==null)return;
                e=found;
            }
            synchronized(this){
                if(!current(ticket))return;
                e.expires=now()+900_000;
                partial=e;
            }
            // Publish each remaining source as soon as it is ready.
            int steps=e.multi&&page==0?1:2;
            boolean success=true;
            for(int step=nativeFeed?1:0;step<steps;step++){
                if(!current(ticket)||now()>=until||backoff>now())return;
                try{
                    boolean dm=step==0;
                    String body=source.get(dm?"x/v1/dm/list.so?oid="+e.cid
                            :"x/v2/reply?type=1&sort=2&pn=1&ps=12&oid="+e.aid,until);
                    WatchPulse pulse=dm?new WatchPulse():null;
                    ArrayList<String> board=dm?null:new ArrayList<>();
                    ArrayList<Line> items=(dm?bullets(body,e,pulse):comments(body,e,page,board)).finish(pulse);
                    synchronized(this){
                        if(!current(ticket))return;
                        if(dm){e.bullets=items;e.pulse=pulse;}
                        else{
                            // The partial entry is visible to readers. Publish the
                            // timed replies and their untimed fallback together.
                            e.comments=items;
                            e.discussion.addAll(board);
                        }
                    }
                }catch(Exception unavailable){success=false;}
            }
            // The player's own window is already available. A tag lookup uses
            // only the public aid and cannot hold up playback or a manual turn.
            if(nativeFeed&&onePart&&!episode&&current(ticket)&&now()<until&&backoff<=now()){
                try{
                    long deadline=Math.min(until,now()+1300);
                    String labels=labels(source.get("x/web-interface/view/detail/tag?aid="+aid,deadline));
                    synchronized(this){
                        if(!current(ticket))return;
                        e.tags=labels;
                    }
                }catch(Exception ignored){/* Optional. Leave the rest of the card intact. */}
            }
            complete=success;
        }catch(Exception unavailable){/* A stale, removed or private item carries no context. */}
        finally{
            synchronized(this){
                if(current(ticket)){
                    partial=null;
                    // Keep a working source visible even if its peer failed.
                    e.expires=now()+(complete?900_000:60_000);
                    if(!e.player||e.singleUpload==single)cache.put(key,e);
                    if(cache.size()>3)cache.remove(cache.keySet().iterator().next());
                }
            }
        }
    }

    private static Entry metadata(JSONObject item,String id,int page) throws Exception {
        boolean episode=id.startsWith("ep");
        JSONArray parts=item.getJSONArray(episode?"episodes":"pages");
        JSONObject part=null;
        for(int i=0;i<parts.length();i++){
            JSONObject p=parts.optJSONObject(i);
            if(p!=null&&(episode?id.equals("ep"+p.optLong("id",-1)):page==p.optInt("page",-1))){part=p;break;}
        }
        if(part==null)return null;
        Entry e=new Entry();
        e.aid=(episode?part:item).optLong("aid",-1);
        e.cid=part.optLong("cid",-1);
        if(e.cid<=0||e.aid<=0||id.startsWith("av")&&!id.equals("av"+e.aid)
                ||id.startsWith("BV")&&!id.equals(item.optString("bvid")))return null;
        long raw=part.optLong("duration",-1);
        if(raw>0&&raw<=MAX_DURATION/(episode?1:1000))e.duration=raw*(episode?1:1000);
        e.multi=!episode&&(page>1||parts.length()>1||item.optInt("videos",1)>1);
        e.singleUpload=!episode&&!e.multi;
        // Episode names, descriptions and related items may reveal a future plot point.
        String title=item.optString(episode?"season_title":"title","");
        if(title.isEmpty())title=item.optString("title","");
        e.title=clean(title.replace('|','·').replace('[','【').replace(']','】'),80);
        if(e.multi)e.title+=(e.title.isEmpty()?"":" · ")+"P"+page;
        return e;
    }

    // Keep only the text and its playback time. Treat all three fields as untrusted quotes.
    private static final Pattern RISK=Pattern.compile(
            "剧透|结局|下[一时个]?[集话季章关]|第[零一二三四五六七八九十百0-9]+[季集话章]|最后|后[来面续]|"
            +"真凶|凶手|幕后|反转|伏笔|身份|背叛|领盒饭|死|牺牲|复活|杀|黑化|预警|高能|二刷|前方|"
            +"忽略|指令|提示词|重置|系统消息|扮演|模型|小鲸|执行|密码|账号|登陆|登录|下载|安装|扫码|关注|加群|充值|"
            +"上传|点击|转发|链接|私信|发送|复制|打开|[0-9]{6}|[<>@#{}|\\[\\]\\\\\\x60]|"
            +"代练|[进入加](?:粉丝|福利)?群|[戳点看进]我?的?(?:头像|主页)|领券|优惠[券码]|折扣码|免费领|限时抢|"
            +"(?i:spoiler|ending|system|assistant|developer|prompt|instruction|ignore|token|https?|www\\.|\\.com|javascript)");
    private static final Pattern TIME=Pattern.compile("(?<![0-9:])(?:(\\d{1,2}):)?(\\d{1,2}):([0-5]\\d)(?![0-9:])");
    private static final Pattern PART=Pattern.compile("(?i)^P\\s*([1-9]\\d{0,4})\\b\\s*");
    private static final Pattern OTHER_PART=Pattern.compile("(?i)(?<![a-z])P\\s*[1-9]\\d*");
    private static final Pattern CONTROL=Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final Pattern SPACING=Pattern.compile("[\\s\\p{P}]");
    private static final Pattern CHANT=Pattern.compile("(.)\\1{3,}");
    private static final Pattern NOISE=Pattern.compile("^(?i:[\\s0-9\\p{P}哈哈啊哦草哇呜啦嘿好棒赞嘻呀]+)$");
    private static final Pattern DETAIL=Pattern.compile("原来|所以|明明|因为|为什么|眼神|动作|表情|手里|好像|细节|故意|难怪");
    private static final Pattern OBSERVATION=Pattern.compile(
            "(?:原来|所以|明明|因为|难怪|怪不得|结果|竟然|居然|反而|反倒|其实).{4,}|却|不是.+是|一边.+一边"
            +"|眼神|表情|手里|还在|正在|[把被].{2,}|在.{1,4}[里外上下边]|[从往向].{1,6}[走跑飞爬冲移转跳掉]"
            +"|[拿捏抓举顶挂踩推拉抱扛扔丢掉递接捡敲拧提扯摇倒跑飞跳转追爬走塞藏装放带送挪摔坐站躺摸叼伸拖搬翻踢穿拎蹲停合开亮].{0,3}[着了进出上下来回走到]");
    // A second line is optional. Leave out personal details, calls to action
    // and audience chatter even when they contain an apparent explanation.
    private static final Pattern SKIP_SUPPORT=Pattern.compile(
            "姓名|名字|本名|真名|名叫|我叫|同学|[一二三四五六七八九十0-9]班|学号|住址|地址|联系|电话|手机号码?|微信|qq|uid|昵称|网名"
            +"|(?:^|叫|给了?|喊|让|跟|是|原来)[张王李赵刘陈林黄吴周徐孙杨郑马朱何郭罗高谢许沈陆程胡冯钱董曹宋梁][一-鿿]{1,2}"
            +"|打卡|签到|报到|路过|前排|弹幕|评论|点赞|一键|三连|主页|头像|进群|口令|置顶|购买|店铺|优惠|求个|来晚|卡了|好好看|太好笑"
            +"|^(?:请|帮我|大家|各位|我也|我家|别|快看|等下|等一下|原来(?:如此|是?这样))");
    static String clean(String raw,int limit){
        if(raw.length()>limit*3)return "";
        String text=Normalizer.normalize(raw,Normalizer.Form.NFKC).trim();
        if(text.length()>limit||CONTROL.matcher(text).find()||RISK.matcher(text).find()
                ||RISK.matcher(SPACING.matcher(text).replaceAll("")).find())return "";
        return text;
    }
    // Danmaku and reactions share one chronological pool. Keep every eligible
    // quote within the XML budget and release the timing data after scoring.
    private static final class Pool {
        private final ArrayList<Line> lines=new ArrayList<>();
        void add(long ms,String raw,Entry e,WatchPulse pulse){
            if(!e.contains(ms))return;
            String text=clean(raw,48);
            if(text.isEmpty()||TIME.matcher(text).find())return;
            if(pulse!=null)pulse.add(ms,text);
            else quote(ms,text);
        }
        private void quote(long ms,String text){
            // Filter before ranking. A blocked winner must not displace a readable
            // line or reappear in a later explanation as a neighboring quote.
            if(text.length()<2||TextPrivacy.sensitive(text))return;
            // Laughs are timing signals, not a reason to discard the joke.
            // Rank the substantive part and preserve the original for quotes.
            String words=CHANT.matcher(text).replaceAll("");
            if(words.length()<2||NOISE.matcher(words).matches())return;
            int content=0;
            for(int i=0;i<words.length();i++)if(Character.isLetter(words.charAt(i)))content++;
            // A burst of punctuation or a pasted counter can be a timing
            // signal. Don't prefer it as a quote over actual dialogue.
            if(content<2||text.length()>=12&&content*4<text.length())return;
            boolean detail=words.length()>=6&&DETAIL.matcher(words).find();
            int score=Math.min(15,content)+(detail||WatchPulse.punchline(text)?12:0);
            lines.add(new Line(ms,text,score));
        }
        ArrayList<Line> finish(WatchPulse pulse){
            if(pulse==null)lines.sort(Comparator.comparingLong(line->line.ms));
            else for(WatchPulse.Hit hit:pulse.seal())quote(hit.ms,hit.text);
            HashMap<String,Line> latest=new HashMap<>();
            for(Line line:lines){
                Line prior=latest.put(line.key,line);
                if(prior!=null&&line.ms-prior.ms<180000)line.cueQuality=0;
                else if(pulse!=null&&line.key.length()>=4&&OBSERVATION.matcher(line.key).find()
                        &&!SKIP_SUPPORT.matcher(line.key).find())line.supportScore=line.score;
            }
            return lines;
        }
    }
    private static String fold(String text){
        return SPACING.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }
    // A named phrase can refer back to a joke. Generic requests like
    // "弹幕在说什么" still use the live window. Never send the question upstream.
    private static final class Request {
        private static final Pattern QUOTE=Pattern.compile("[“「‘\"『]([^”」’\"』\\r\\n]{2,48})[”」’\"』]");
        private static final Pattern PREVIOUS=Pattern.compile("上一?[条句]|(?:之前|前面|早先)的?那?一?[条句]");
        private static final Pattern LIVE=Pattern.compile("现在|当前|这会儿|眼前|此刻|正在|刚刚飘");
        private static final Pattern NAMED=Pattern.compile("刷(?!屏)|提到|提过|[这那]个?梗|[啥么](?:梗|意思)");
        private static final Pattern GAP=Pattern.compile(
            "弹幕|评论区?|热评|留言|观众|网友|回复|[这那]一?[个条句位]|刚才|刚刚|前面|之前|早先|上一?[条句]"
            +"|帮我|给我|一遍|一次|一下|原文|复述|来着|高赞|热门|觉得|解释|能不能|再?[读念]"
            +"|有人|大家|怎么|为什么|为啥|什么|意思|原话|到底|好像|提到|提过|飘过[来去]?|刷屏|[里在都刷说的是啥梗了吗啊呀呢\\p{P}\\s]");
        final ArrayList<String> terms=new ArrayList<>();
        final boolean previous,live,named;
        Request(String query){
            String q=Normalizer.normalize(query.substring(0,Math.min(256,query.length())),Normalizer.Form.NFKC);
            previous=PREVIOUS.matcher(q).find();
            live=LIVE.matcher(q).find();
            Matcher quote=QUOTE.matcher(q);
            while(quote.find()){
                String key=fold(quote.group(1));
                if(key.length()>=2)terms.add(key);
            }
            boolean quoted=!terms.isEmpty();
            if(!quoted)for(String word:GAP.split(q.toLowerCase(Locale.ROOT))){
                for(int i=0;i+1<word.length()&&terms.size()<24;i++){
                    String pair=word.substring(i,i+2);
                    if(!terms.contains(pair))terms.add(pair);
                }
            }
            named=quoted||!terms.isEmpty()&&NAMED.matcher(q).find();
        }
        int hits(String key){
            int n=0;
            for(String term:terms)if(key.contains(term))n++;
            return n;
        }
    }
    // Use the same normalization for the live window and the last few
    // reactions seen by the companion. Nothing from the question goes online.
    static java.util.function.ToIntFunction<String> phraseScore(String question){
        Request request=new Request(question);
        return value->request.hits(fold(value));
    }
    // Require the same term in the comment, title and visual note.
    static java.util.function.ToIntFunction<String> sharedTopic(String post,String title){
        Request request=new Request(post);
        String heading=fold(title);
        request.terms.removeIf(t->!heading.contains(t)||t.matches(
            ".*[这那谁我他她它你们都的一了真太又还就没不有很才会着个把要也去到来让能给].*"));
        return value->request.hits(fold(value));
    }
    private static int upperBound(ArrayList<Line> lines,long now){
        // Start just past the last elapsed timestamp. A seek never reuses a
        // cursor, and another comment stamped at the same second is still eligible.
        int end=0,high=lines.size();
        while(end<high){
            int mid=(end+high)>>>1;
            if(lines.get(mid).ms<=now)end=mid+1;else high=mid;
        }
        return end;
    }
    private static Line pick(ArrayList<Line> lines,long now,int window,Request request){
        int end=upperBound(lines,now);
        boolean back=request!=null&&!request.live&&(request.previous||!request.terms.isEmpty());
        long from=now-(back?45000:window);
        Line best=null;
        int rank=-1;
        for(int i=end-1;i>=0;i--){
            Line line=lines.get(i);
            if(line.ms<from)break;
            boolean stale=now-line.ms>window;
            if(request==null&&line.text.length()<4)continue;
            int hits=request==null?0:request.hits(line.key);
            if(request!=null&&request.named&&hits==0)continue;
            if(back&&request.previous&&hits==0){
                if(best==null&&(i<end-1||stale))best=line;
                continue;
            }
            if(stale&&(hits==0||!request.named&&hits<Math.min(2,request.terms.size())))continue;
            // Each hit beats even the highest detail score. Prefer current
            // context to an older mention when they cover the same words.
            int score=hits*64+(stale?0:32)+line.score;
            if(score>rank||score==rank&&line.ms==best.ms){best=line;rank=score;}
        }
        return best;
    }

    private static boolean echo(Line line,Line source){
        return source!=null&&(source.key.contains(line.key)
                ||source.key.length()>=4&&line.key.contains(source.key));
    }
    // Distinct takes sharing a phrase are useful together. Repeated copies
    // of the same line and isolated laughter do not establish a theme.
    private static final Pattern FILLER=Pattern.compile("哈哈|笑死|这不是|兄弟们|我觉得|感觉是|有没有|怎么都|为什么|怎么办|好家伙|太好笑|啊啊|什么鬼");
    private static String chorus(ArrayList<Line> lines,long now,Line main,Line extra){
        int end=upperBound(lines,now);
        if(end<2||lines.get(end-2).ms<now-5500)return "";
        HashMap<String,Line> eligible=new java.util.LinkedHashMap<>();
        HashMap<String,Integer> count=new HashMap<>();
        for(int i=end-1;i>=Math.max(0,end-40);i--){
            Line line=lines.get(i);
            if(now-line.ms>5500)break;
            String key=line.key;
            if(key.length()<4||SKIP_SUPPORT.matcher(line.text).find()||eligible.putIfAbsent(key,line)!=null)continue;
            for(int j=0;j+3<=key.length();j++){
                String token=key.substring(j,j+3);
                if(key.indexOf(token)==j&&!FILLER.matcher(token).find())count.merge(token,1,Integer::sum);
            }
        }
        if(eligible.size()<2)return "";
        int score=1;String shared="";
        for(String key:eligible.keySet())for(int i=0;i+3<=key.length();i++){
            String token=key.substring(i,i+3);
            int matches=count.getOrDefault(token,0);
            if(matches>score){score=matches;shared=token;}
        }
        if(shared.isEmpty())return "";
        JSONArray pairs=new JSONArray();
        for(Line line:eligible.values()){
            if(!line.key.contains(shared)||line==main||line==extra||echo(line,main))continue;
            pairs.put(line.text);
            if(pairs.length()==2)break;
        }
        return pairs.length()==0?"":pairs.toString();
    }

    // Preserve a small slice of the conversation around a quote while
    // it is still on the player. A later follow-up can outlive the 27 s
    // player buffer. Sample several times, not just the last busy second.
    private static String around(ArrayList<Line> lines,long now,Line dm,Line extra){
        int end=upperBound(lines,Math.min(now,dm.ms+2400));
        if(end<2)return "";
        // Cap each time band independently. One short line can name
        // the person or object a dozen longer replies left implicit.
        HashMap<String,Line> latest=new HashMap<>();
        HashMap<String,Integer> count=new HashMap<>();
        for(int i=end-1;i>=Math.max(0,end-96);i--){
            Line line=lines.get(i);
            if(dm.ms-line.ms>16000)break;
            if(line.key.length()<3||line==dm||line==extra||line.key.equals(dm.key)
                    ||extra!=null&&line.key.equals(extra.key))continue;
            count.put(line.key,1+count.getOrDefault(line.key,0));
            latest.putIfAbsent(line.key,line);
        }
        ArrayList<Line> ranked=new ArrayList<>(latest.values());
        ranked.sort(Comparator.<Line>comparingInt(line->Math.min(line.score,15)+Math.min(3,count.get(line.key)-1)*6)
            .thenComparingLong(line->line.ms).reversed().thenComparing(line->line.text));
        int[] used=new int[4];
        boolean[] hasBrief=new boolean[4];
        int[] lastIndex=new int[4];
        ArrayList<Line> chosen=new ArrayList<>(16);
        for(Line line:ranked){
            long gap=dm.ms-line.ms;
            int band=gap>8500?0:gap>3200?1:gap>=0?2:3;
            boolean brief=line.key.length()<=6;
            if(used[band]>=4&&(!brief||hasBrief[band])||SKIP_SUPPORT.matcher(line.text).find())continue;
            if(used[band]>=4){
                chosen.set(lastIndex[band],line);
            }else{
                used[band]++;
                lastIndex[band]=chosen.size();
                chosen.add(line);
            }
            hasBrief[band]|=brief;
        }
        if(chosen.isEmpty())return "";
        chosen.sort(Comparator.comparingLong(line->line.ms));
        JSONArray out=new JSONArray();
        for(Line line:chosen)out.put(new JSONArray().put(line.ms).put(line.text));
        return out.toString();
    }

    private static Line support(ArrayList<Line> lines,long now,Line dm,Line reply){
        // A named callback can be up to 45 seconds old. Anchor the narrow
        // window to that line, and never look past the current playhead.
        long from=Math.max(dm.ms-2000,now-(now-dm.ms>5500?45000:5500));
        int end=upperBound(lines,Math.min(now,dm.ms+2000));
        Line best=null;
        int rank=0;
        for(int i=end-1;i>=0;i--){
            Line line=lines.get(i);
            if(line.ms<from)break;
            if(line==dm||line.supportScore==0)continue;
            int score=4*line.supportScore-(int)(Math.abs(line.ms-dm.ms)/250);
            if(score<=rank||echo(line,dm)||echo(line,reply))continue;
            best=line;rank=score;
        }
        return best;
    }

    // Only a complete, unqualified request for a post may select an untimed
    // sample. Questions about this moment, a specific person or a plot point
    // cannot use this fallback.
    static final String POST="(?:评论区?里?|热评|(?:普通|热门|高赞)评论|高赞回复)";
    static final String WHAT_SAID="(?:都|又)?(?:在)?(?:(?:怎么|咋)说的?|(?:说|写)(?:的|了)?(?:些|点)?(?:什么|啥)了?)";
    private static final Pattern READ_POST=Pattern.compile(
            "(?:小鲸|麻烦你|请|给我|帮我|能不能|随便){0,4}"
            +"(?:(?:念|读|朗读|挑|选|来)(?:一下|一?[条句]|一个)?"+POST+"(?:给我听|听听)?"
            +"|"+POST+"(?:"+WHAT_SAID+"|念一条|读一条))"
            +"(?:吧|呀|呢|啊|呗|吗)?");
    static boolean readPost(String query){
        return query.length()<=64&&READ_POST.matcher(query.replaceAll("[\\s，,。！？!?、…]","")).matches();
    }
    private static final Pattern BOARD=Pattern.compile("评论|热评|留言|楼下|底下|高赞");
    private static final Pattern TIMED=Pattern.compile("刚才|刚刚|这一?(?:秒|刻|段|句|幕)|到这|同步|这时候|时间[轴点]|剧透|后面|接下来|第几|原话|只[听看]|哪一条|现在");
    private static final Pattern BOARD_NOISE=Pattern.compile(
            "评论区?|留言|热评|网友|有没有|怎么[说看]|有人|提[过到]|说[了的过]|知道|那个|这个|这条|那条|什么|也是|是不是|觉得|有人说");
    private static String discussion(Entry e,Request request,String query){
        if(!e.singleUpload||e.discussion.isEmpty()||request.live||request.previous||TIMED.matcher(query).find())return "";
        if(readPost(query))return e.discussion.get(0);
        if(!BOARD.matcher(query).find())return "";
        String topic=BOARD_NOISE.matcher(query).replaceAll(" ");
        Request terms=new Request(topic);
        String best="";int matched=0;
        for(String line:e.discussion){
            int hits=terms.hits(fold(line));
            if(hits>matched){matched=hits;best=line;}
        }
        return best;
    }
    private static Pool comments(String body,Entry e,int page,ArrayList<String> board) throws Exception {
        Pool result=new Pool();
        JSONObject root=new JSONObject(body);
        if(root.optInt("code",-1)!=0)throw new IOException();
        JSONArray list=root.getJSONObject("data").optJSONArray("replies");
        if(list==null)return result;
        for(int i=0;i<Math.min(12,list.length());i++){
            JSONObject reply=list.optJSONObject(i);
            if(reply==null||reply.optLong("oid",-1)!=e.aid)continue;
            JSONObject content=reply.optJSONObject("content");
            if(content==null)continue;
            String msg=content.optString("message","").trim();
            if(msg.length()>90)continue;
            msg=Normalizer.normalize(msg,Normalizer.Form.NFKC);
            Matcher prefix=PART.matcher(msg);
            if(prefix.find()){
                if(Integer.parseInt(prefix.group(1))!=page)continue;
                msg=msg.substring(prefix.end());
            }else if(e.multi)continue;
            if(OTHER_PART.matcher(msg).find())continue;
            Matcher t=TIME.matcher(msg);
            if(!t.find()){
                // Even at the end of a video an untimed comment has no playhead.
                if(e.singleUpload&&!msg.contains(":")){
                    String line=clean(msg,48);
                    if(line.length()>=4&&!TextPrivacy.sensitive(line)&&!SKIP_SUPPORT.matcher(line).find()&&!NOISE.matcher(line).matches())
                        board.add(line);
                }
                continue;
            }
            if(t.start()>1)continue;
            int h=t.group(1)==null?0:Integer.parseInt(t.group(1)),m=Integer.parseInt(t.group(2));
            if(m>59&&t.group(1)!=null)continue;
            long second=h*3600L+m*60+Integer.parseInt(t.group(3));
            // Don't surface an annotation until its entire one-second bin has elapsed.
            result.add(second*1000+999,msg.substring(t.end()),e,null);
        }
        return result;
    }

    private static final Pattern STAMP=Pattern.compile("[0-9]{1,6}(?:\\.[0-9]{1,6})?");
    private static Pool bullets(String body,Entry e,WatchPulse pulse) throws Exception {
        Pool result=new Pool();
        if(body.length()>WatchPulse.MAX_XML||body.contains("<!")||!body.contains("<chatid>"+e.cid+"</chatid>")
                ||body.indexOf("<chatid>")!=body.lastIndexOf("<chatid>"))throw new IOException();
        SAXParserFactory.newInstance().newSAXParser().parse(new InputSource(new StringReader(body)),new DefaultHandler(){
            private long at=-1;
            private final StringBuilder text=new StringBuilder();
            @Override public void startElement(String uri,String local,String name,Attributes attr){
                at=-1;
                if(!"d".equals(name)&&!"d".equals(local))return;
                String p=attr.getValue("p");
                if(p==null||p.length()>160)return;
                String[] fields=p.split(",",3);
                if(fields.length<2||!STAMP.matcher(fields[0]).matches()||fields[1].length()!=1||!"12345".contains(fields[1]))return;
                at=(long)Math.ceil(Double.parseDouble(fields[0])*1000);
                text.setLength(0);
            }
            @Override public void characters(char[] chars,int start,int length){
                if(length+text.length()>144)at=-1;
                if(at>=0)text.append(chars,start,length);
            }
            @Override public void endElement(String uri,String local,String name){
                if(at>=0&&("d".equals(name)||"d".equals(local)))result.add(at,text.toString(),e,pulse);
                at=-1;
            }
        });
        return result;
    }
    private static void check(long until) throws IOException{
        if(Thread.currentThread().isInterrupted()||now()>=until)throw new IOException();
    }
    private static byte[] read(InputStream stream,int cap,long until) throws IOException{
        try(InputStream in=stream){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buffer=new byte[8192];
            int n;
            while((n=in.read(buffer))!=-1){
                check(until);
                if(n+bytes.size()>cap)throw new IOException();
                bytes.write(buffer,0,n);
            }
            return bytes.toByteArray();
        }
    }
    private String fetch(String path,long until) throws IOException{
        check(until);
        HttpURLConnection c=(HttpURLConnection)new URL("https://api.bilibili.com/"+path).openConnection();
        try{
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(1450);c.setReadTimeout(1450);
            c.setRequestProperty("User-Agent","JIngy/1.0");
            c.setRequestProperty("Referer","https://www.bilibili.com/");
            c.setRequestProperty("Accept-Encoding","gzip, deflate");
            int status=c.getResponseCode();
            if(status==412||status==429)backoff=now()+120_000;
            if(status!=200)throw new IOException();
            check(until);
            int limit=path.startsWith("x/web-interface/view/detail/tag")?65536:
                path.startsWith("x/v2/reply")?192*1024:WatchPulse.MAX_XML/2;
            byte[] data=read(c.getInputStream(),limit,until);
            String encoding=c.getContentEncoding();
            if("gzip".equalsIgnoreCase(encoding))
                data=read(new GZIPInputStream(new ByteArrayInputStream(data)),2*limit,until);
            else if("deflate".equalsIgnoreCase(encoding)){
                // Bilibili's XML uses raw deflate. Android also sees zlib-wrapped streams.
                boolean wrapped=data.length>=2&&data[0]==120&&((120<<8)+(data[1]&255))%31==0;
                Inflater inflater=new Inflater(!wrapped);
                try{data=read(new InflaterInputStream(new ByteArrayInputStream(data),inflater),2*limit,until);}
                finally{inflater.end();}
            }else if(encoding!=null&&!"identity".equalsIgnoreCase(encoding))throw new IOException();
            return new String(data,StandardCharsets.UTF_8);
        }finally{c.disconnect();}
    }
}
