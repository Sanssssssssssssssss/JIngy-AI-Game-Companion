package cn.xiaojing.duo;

import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Explicit live probe. No titles, dialogue, public IDs, authors or raw responses in the output. */
public final class Sample {
    private static final long STEP=850;
    // Independent textual proxies, evaluated only after the clock has made its choice.
    private static final Pattern SPECIFIC=Pattern.compile(
        "推开|拉开|递给|拿着|放下|抱着|伸手|转头|回头|抬头|低头|躲|藏|盯|笑了|停了|变成|回去|看见|看出|"
        +"声音|台词|镜头|背景|衣服|颜色|左边|右边|这里|这段|这个时候|刚才|居然|竟然|结果|但是|其实|"
        +"意味着|说明|证明|取决于|如果|假如|比如|相当于|应该|可能|区别|不是.{1,10}是|越.{1,5}越");
    private static final Pattern CHAT=Pattern.compile(
        "打卡|签到|路过|来了|第一|前排|报道|报到|三连|投币|空降|支持|爷青|弹幕|进度条|完结|再见|"
        +"[0-9]{4}年|同款|老婆|老公|好帅|好看|可爱|哈哈|笑死|卧槽|好耶|好评|加油|帅爆|[6６]{3}|[wW]{3}");
    private static final Pattern TOKEN=Pattern.compile("[a-z][a-z0-9]{0,18}:(?:BV[0-9A-Za-z]{10}|(?:av|ep)[1-9][0-9]{0,15})/[1-9][0-9]{0,3}");
    private static final Field PENDING,DETAIL;
    static {
        try {
            PENDING=BiliFeed.class.getDeclaredField("pending");PENDING.setAccessible(true);
            DETAIL=BiliFeed.class.getDeclaredField("DETAIL");DETAIL.setAccessible(true);
        }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static int bit(boolean value){return value?1:0;}
    private static void collect(BiliFeed feed,Path folder,String item)throws Exception{
        if(!TOKEN.matcher(item).matches())throw new IllegalArgumentException("expected label:media/part");
        String[] parts=item.split("[:/]");
        String label=parts[0],id=parts[1];int part=Integer.parseInt(parts[2]);
        feed.warm(id,part);
        ((Future<?>)PENDING.get(feed)).get(12,TimeUnit.SECONDS);
        long length=feed.at(id,part,-1).durationMs;
        if(length<=0){System.out.println(label+" metadata unavailable");return;}
        WatchClock clock=new WatchClock();
        Pattern detail=(Pattern)DETAIL.get(null);
        Set<Long> bullets=new HashSet<>(),comments=new HashSet<>();
        int offered=0,scheduled=0,rich=0,noise=0;
        try(BufferedWriter out=Files.newBufferedWriter(folder.resolve(label+".csv"),StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW)){
            out.write("now,bullet,comment,score,repeat,concrete,chatter,baseline\n");
            for(long now=0;now<length;now+=STEP){
                clock.update(label,now,now,true,1);
                BiliFeed.Snapshot s=feed.at(id,part,now);
                if(s.bulletMs>now||s.commentMs>now)throw new AssertionError("future");
                if(s.bulletMs<0&&s.commentMs<0)continue;
                if(s.bulletMs>=0)bullets.add(s.bulletMs);
                if(s.commentMs>=0)comments.add(s.commentMs);
                String slot=clock.due(now,s.bulletMs,s.commentMs,false);
                if(!slot.isEmpty()){clock.take(now,slot);scheduled++;}
                String text=s.bulletMs>=0?s.bullet:s.comment;
                boolean echo=s.cueQuality==0;
                int score=echo?Math.min(15,text.length())+(detail.matcher(text).find()?12:0):s.cueQuality;
                boolean concrete=SPECIFIC.matcher(text).find(),chat=CHAT.matcher(text).find();
                out.write(now+","+s.bulletMs+","+s.commentMs+","+score+","+bit(echo)+","+
                    bit(concrete)+","+bit(chat)+","+bit(!slot.isEmpty())+"\n");
                if(!slot.isEmpty()){
                    if(concrete&&!chat&&!echo)rich++;
                    if(chat||echo)noise++;
                }
                offered++;
            }
        }
        System.out.printf(Locale.ROOT,
            "%s duration_ms=%d unique_dm=%d replies=%d offered=%d baseline=%d concrete=%d chatter_or_echo=%d%n",
            label,length,bullets.size(),comments.size(),offered,scheduled,rich,noise);
    }
    public static void main(String[] args)throws Exception{
        if(args.length<3||!"--live".equals(args[0]))throw new IllegalArgumentException("--live OUTPUT label:media/part ...");
        Path folder=Files.createDirectories(Paths.get(args[1]));
        try(BiliFeed feed=new BiliFeed()){
            for(int i=2;i<args.length;i++)collect(feed,folder,args[i]);
        }
    }
}
