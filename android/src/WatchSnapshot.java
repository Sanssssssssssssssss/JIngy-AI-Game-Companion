package cn.xiaojing.duo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Immutable, local-only projection of one player. Times use elapsedRealtime in ms. */
final class WatchSnapshot {
    final boolean granted,connected,active,playing;
    final String pkg,title,mediaId,url;
    // Zero means the player supplied an upload ID without a part number.
    final int page;
    final long positionMs,durationMs;
    final float speed;
    private final long sampled;
    // A local marker for the selected playback session. Never serialize the controller token.
    private final Object origin;

    private WatchSnapshot(boolean granted,boolean connected,String pkg,String title,String id,int page,
                          boolean playing,long position,long duration,float speed,long sampled,Object origin){
        this.origin=origin;
        this.granted=granted;this.connected=connected;this.pkg=pkg;active=!pkg.isEmpty();
        this.title=title;mediaId=id;this.page=page;
        url=id.isEmpty()?"":"https://www.bilibili.com/"+(id.startsWith("ep")?"bangumi/play/":"video/")
                +id+(page==0||id.startsWith("ep")?"":"?p="+page);
        this.playing=playing;positionMs=position;durationMs=duration;this.speed=speed;this.sampled=sampled;
    }
    static WatchSnapshot empty(boolean granted,boolean connected){
        return new WatchSnapshot(granted,connected,"","","",0,false,-1,-1,0,0,null);
    }
    boolean sameSource(WatchSnapshot other){
        return origin==other.origin&&pkg.equals(other.pkg)&&granted==other.granted&&connected==other.connected;
    }
    static boolean accepts(String pkg){
        return "tv.danmaku.bili".equals(pkg)||"tv.danmaku.bilibilihd".equals(pkg)
                ||"com.bilibili.app.in".equals(pkg)||"com.bilibili.app.blue".equals(pkg);
    }

    // Playback URIs can be signed CDN links. Keep only a public media key and part.
    private static final String VIDEO="BV[0-9A-Za-z]{10}|av[1-9][0-9]{0,15}";
    private static final String EP="ep[1-9][0-9]{0,15}";
    private static final String SITE="(?:https?://(?:(?:m|www)\\.)?bilibili\\.com/|bilibili://)";
    private static final Pattern LINK=Pattern.compile(
            "(?:"+SITE+"video/("+VIDEO+")/?|"+SITE+"bangumi/play/("+EP+")/?"
            +"|bilibili://video/([1-9][0-9]{0,15})/?|("+VIDEO+"|"+EP+"))(?:\\?([^#]*))?(?:#.*)?");
    private static final Pattern PART=Pattern.compile("(?:^|&)[pP](?:=([^&]*))?(?=&|$)");
    static WatchSnapshot fromLink(String value){
        if(value==null||value.length()>2048)return empty(false,false);
        Matcher m=LINK.matcher(value.trim());
        if(!m.matches())return empty(false,false);
        String id=m.group(1)!=null?m.group(1):m.group(2)!=null?m.group(2):
                m.group(3)!=null?"av"+m.group(3):m.group(4);
        int page=id.startsWith("ep")?1:0;
        if(!id.startsWith("ep")&&m.group(5)!=null){
            Matcher part=PART.matcher(m.group(5));
            if(part.find()){
                String digits=part.group(1);
                if(digits==null||!digits.matches("[0-9]{1,5}")||part.find())return empty(false,false);
                page=Integer.parseInt(digits);
                if(page<1||page>10000)return empty(false,false);
            }
        }
        return new WatchSnapshot(false,false,"","",id,page,false,-1,-1,0,0,null);
    }
    static WatchSnapshot fromMetadata(String uri,String identifier){
        WatchSnapshot link=fromLink(uri);
        if(link.page>0)return link;
        WatchSnapshot other=fromLink(identifier);
        return link.mediaId.isEmpty()||link.mediaId.equals(other.mediaId)&&other.page>0?other:link;
    }

    static WatchSnapshot player(String pkg,String title,WatchSnapshot key,boolean playing,long position,
                                long duration,float speed,long sampled){
        return player(pkg,title,key,playing,position,duration,speed,sampled,null);
    }
    static WatchSnapshot player(String pkg,String title,WatchSnapshot key,boolean playing,long position,
                                long duration,float speed,long sampled,Object origin){
        if(!accepts(pkg))return empty(true,true);
        duration=duration>0?duration:-1;
        position=position<0?-1:duration<0?position:Math.min(position,duration);
        String name=title==null?"":title.replaceAll("[\\p{Cntrl}\\p{Cf}]"," ").trim();
        // WatchMoment bounds the display title after deriving the full media identity.
        float rate=playing&&speed>0&&speed<=16?speed:0;
        return new WatchSnapshot(true,true,pkg,name,key.mediaId,key.page,playing&&rate>0,
                position,duration,rate,sampled,origin);
    }
    WatchSnapshot at(long now){
        if(!playing||positionMs<0||sampled<=0||now<sampled)return this;
        long position=(long)(positionMs+(now-sampled)*(double)speed);
        boolean ended=durationMs>0&&position>=durationMs;
        return new WatchSnapshot(true,true,pkg,title,mediaId,page,!ended,
                ended?durationMs:position,durationMs,ended?0:speed,now,origin);
    }
}
