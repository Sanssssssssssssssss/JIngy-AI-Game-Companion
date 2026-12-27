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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.TreeMap;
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
        final String title,bullet,comment;
        final long durationMs,bulletMs,commentMs;
        final int cueQuality;
        private Snapshot(String title,long duration,Line dm,Line reply){
            this.title=title;durationMs=duration;
            bullet=dm==null?"":dm.text;bulletMs=dm==null?-1:dm.ms;
            comment=reply==null?"":reply.text;commentMs=reply==null?-1:reply.ms;
            cueQuality=Math.max(dm==null?0:dm.cueQuality,reply==null?0:reply.cueQuality);
        }
    }
    private static final Snapshot EMPTY=new Snapshot("",-1,null,null);
    private static final Pattern ID=Pattern.compile("BV[0-9A-Za-z]{10}|(?:av|ep)[1-9][0-9]{0,15}");
    private static final long MAX_DURATION=48*60*60*1000L;
    private static final class Entry {
        long aid,cid,duration=-1,expires;
        String title="";
        boolean multi,singleUpload,player;
        TreeMap<Long,Line> bullets=new TreeMap<>(),comments=new TreeMap<>();
        boolean contains(long ms){return ms>=0&&ms<=(player?MAX_DURATION:duration);}
    }
    private static final class Line {
        final String text;
        final long ms;
        final int score;
        int cueQuality;
        Line(long ms,String text,int score){this.ms=ms;this.text=text;this.score=score;cueQuality=score;}
    }

    private static long now(){return System.nanoTime()/1_000_000;}
    private final LinkedHashMap<String,Entry> cache=new LinkedHashMap<>(4,.75f,true);
    private final ScheduledThreadPoolExecutor worker=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"bili-feed");t.setDaemon(true);return t;
    });
    private String active="",window="";
    private Entry partial;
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
            active=key;window=route;
        }
    }
    private synchronized void enqueue(String id,int page,long aid,long cid){
        if(worker.isShutdown())return;
        if(id==null||!ID.matcher(id).matches()||page<0||page>10000
                ||id.startsWith("ep")&&page!=1&&!(cid>0&&page==0)){
            if(cid>0)select("","");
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
        if(!window.equals(id+"/"+page))return EMPTY;
        Entry e=partial!=null?partial:cache.get(active);
        if(e==null||e.expires<=now())return EMPTY;
        boolean valid=e.contains(positionMs);
        Line dm=valid?pick(e.bullets,positionMs,5500):null;
        Line reply=valid?pick(e.comments,positionMs,10000):null;
        if(dm!=null&&reply!=null&&dm.text.equals(reply.text))reply=null;
        return new Snapshot(e.title,e.duration,dm,reply);
    }
    synchronized void clear(){
        select("","");cache.clear();
    }
    @Override public synchronized void close(){clear();worker.shutdownNow();}

    private synchronized boolean current(long ticket){
        return ticket==generation&&!Thread.currentThread().isInterrupted();
    }
    private void load(String id,int page,long aid,long cid,String key,long ticket){
        long until=now()+5000;
        synchronized(this){
            if(!current(ticket)||backoff>now())return;
            nextStart=now()+2500;
        }
        Entry e=new Entry();
        boolean complete=false;
        try{
            boolean episode=id.startsWith("ep");
            if(cid>0){
                e.aid=aid;e.cid=cid;e.player=true;
                // A cid scopes danmaku, but the reply thread is shared by all
                // parts of an upload. Only episode IDs establish a single story.
                e.multi=!episode;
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
            // Publish metadata, then danmaku, then comments. Neither source depends on the other.
            int steps=e.multi&&page==0?1:2;
            boolean success=true;
            for(int step=0;step<steps;step++){
                if(!current(ticket)||now()>=until||backoff>now())return;
                try{
                    boolean dm=step==0;
                    String body=source.get(dm?"x/v1/dm/list.so?oid="+e.cid
                            :"x/v2/reply?type=1&sort=2&pn=1&ps=12&oid="+e.aid,until);
                    TreeMap<Long,Line> items=dm?bullets(body,e):comments(body,e,page);
                    markRepeats(items);
                    synchronized(this){
                        if(!current(ticket))return;
                        if(dm)e.bullets=items;else e.comments=items;
                    }
                }catch(Exception unavailable){success=false;}
            }
            complete=success;
        }catch(Exception unavailable){/* A stale, removed or private item carries no context. */}
        finally{
            synchronized(this){
                if(current(ticket)){
                    partial=null;
                    // Keep a working source visible even if its peer failed.
                    e.expires=now()+(complete?900_000:60_000);
                    cache.put(key,e);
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
        e.multi=!episode&&parts.length()>1;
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
            "剧透|结局|下[一时个]?[集话季章]|第[零一二三四五六七八九十百0-9]+[季集话章]|最后|后[来面续]|"
            +"真凶|凶手|幕后|反转|伏笔|身份|背叛|领盒饭|死|牺牲|复活|杀|黑化|预警|高能|二刷|前方|"
            +"忽略|指令|提示词|重置|系统消息|扮演|模型|小鲸|执行|密码|账号|登陆|登录|下载|安装|扫码|关注|加群|充值|"
            +"上传|点击|转发|链接|私信|发送|复制|打开|[0-9]{6}|[<>@#{}|\\[\\]\\\\\\x60]|"
            +"(?i:spoiler|ending|system|assistant|developer|prompt|instruction|ignore|token|https?|www\\.|\\.com|javascript)");
    private static final Pattern TIME=Pattern.compile("(?<![0-9:])(?:(\\d{1,2}):)?(\\d{1,2}):([0-5]\\d)(?![0-9:])");
    private static final Pattern PART=Pattern.compile("(?i)^P\\s*([1-9]\\d{0,3})\\b\\s*");
    private static final Pattern CONTROL=Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final Pattern SPACING=Pattern.compile("[\\s\\p{P}]");
    private static final Pattern NOISE=Pattern.compile("(.)\\1{3,}|^(?i:[\\s0-9\\p{P}哈哈啊哦草哇呜啦嘿好棒赞嘻呀]+)$");
    private static final Pattern DETAIL=Pattern.compile("原来|所以|明明|因为|为什么|眼神|动作|表情|手里|好像|细节|故意|难怪");
    static String clean(String raw,int limit){
        if(raw.length()>limit*3)return "";
        String text=Normalizer.normalize(raw,Normalizer.Form.NFKC).trim();
        if(text.length()>limit||CONTROL.matcher(text).find()||RISK.matcher(text).find()
                ||RISK.matcher(SPACING.matcher(text).replaceAll("")).find())return "";
        return text;
    }
    private static void add(TreeMap<Long,Line> out,long ms,String raw,Entry e){
        if(!e.contains(ms)||out.size()>=4096)return;
        String text=clean(raw,48);
        if(text.length()<4||TIME.matcher(text).find()||NOISE.matcher(text).find())return;
        // Prefer observations with a reason or a visible detail over generic applause.
        int score=Math.min(15,text.length())+(DETAIL.matcher(text).find()?12:0);
        Line old=out.get(ms);
        if(old==null||score>old.score)out.put(ms,new Line(ms,text,score));
    }
    private static Line pick(TreeMap<Long,Line> lines,long now,int window){
        Line best=null;
        for(Line l:lines.subMap(now-window,true,now,true).descendingMap().values()){
            if(best==null||l.score>best.score)best=l;
        }
        return best;
    }

    // The wire order need not match playback. Only earlier lines may affect a cue.
    // Compute once on the worker, retaining no extra text when publishing the pool.
    private static void markRepeats(TreeMap<Long,Line> lines){
        HashMap<String,Long> latest=new HashMap<>();
        for(Line line:lines.values()){
            String key=SPACING.matcher(line.text).replaceAll("").toLowerCase(Locale.ROOT);
            Long prior=latest.put(key,line.ms);
            if(prior!=null&&line.ms-prior<180000)line.cueQuality=0;
        }
    }

    private static TreeMap<Long,Line> comments(String body,Entry e,int page) throws Exception {
        TreeMap<Long,Line> result=new TreeMap<>();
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
            Matcher prefix=PART.matcher(msg);
            if(prefix.find()){
                if(Integer.parseInt(prefix.group(1))!=page)continue;
                msg=msg.substring(prefix.end());
            }else if(e.multi)continue;
            Matcher t=TIME.matcher(msg);
            if(!t.find()){
                // Untimed comments about an upload belong to the post-watch discussion.
                // Episode and multipart threads may describe more than the current part.
                if(e.singleUpload&&!msg.contains(":")&&!msg.contains("："))add(result,e.duration,msg,e);
                continue;
            }
            if(t.start()>1)continue;
            int h=t.group(1)==null?0:Integer.parseInt(t.group(1)),m=Integer.parseInt(t.group(2));
            if(m>59&&t.group(1)!=null)continue;
            long second=h*3600L+m*60+Integer.parseInt(t.group(3));
            // Don't surface an annotation until its entire one-second bin has elapsed.
            add(result,second*1000+999,msg.substring(t.end()),e);
        }
        return result;
    }

    private static final Pattern STAMP=Pattern.compile("[0-9]{1,6}(?:\\.[0-9]{1,6})?");
    private static TreeMap<Long,Line> bullets(String body,Entry e) throws Exception {
        TreeMap<Long,Line> result=new TreeMap<>();
        if(body.contains("<!")||!body.contains("<chatid>"+e.cid+"</chatid>")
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
                if(at>=0&&("d".equals(name)||"d".equals(local)))add(result,at,text.toString(),e);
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
            int limit=path.startsWith("x/v2/reply")?192*1024:1024*1024;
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
