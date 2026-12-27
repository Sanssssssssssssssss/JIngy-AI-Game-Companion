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
    private static long clock(String value){
        if(value==null||!value.matches("(?:[0-9]{1,2}:)?[0-9]{1,2}:[0-5][0-9]"))return -1;
        long seconds=0;
        for(String part:value.split(":")){
            int n=Integer.parseInt(part);
            if(seconds>0&&n>=60)return -1;
            seconds=seconds*60+n;
        }
        return seconds*1000;
    }
    // BiliDuo rc73 exposes controls to accessibility, but no MediaSession.
    // Keep this path separate so it cannot override an unrelated media controller.
    static WatchSnapshot controls(String[] p,long now){
        if(p==null||p.length<4||p[0]==null||p[0].trim().isEmpty()||p[0].length()>240)return null;
        long at=clock(p[1]),duration=clock(p[2]);
        if(at<0||duration<=0||at>duration||!"play".equals(p[3])&&!"pause".equals(p[3]))return null;
        float rate=p.length>4&&p[4]!=null&&p[4].matches("[0-4](?:[.][0-9]{1,2})?[xX×]")
                ?Float.parseFloat(p[4].substring(0,p[4].length()-1)):1f;
        boolean playing="play".equals(p[3])&&at<duration;
        return new WatchSnapshot(false,false,"cn.xfangfang.biliduo",p[0].trim(),"",0,
                playing,at,duration,playing&&rate>0?rate:0,now,null);
    }
    static WatchSnapshot linked(String title,String bvid,long aid,long ep,int part,long at,long duration,
                                boolean playing,float speed,long sampled){
        if(at<0||at>359999000L||part<0||part>10000||duration>0&&at>duration+1500||
                !Float.isFinite(speed)||speed<=0||speed>16)return null;
        String id=ep>0?"ep"+ep:bvid!=null&&bvid.matches(VIDEO)?bvid:aid>0?"av"+aid:"";
        if(id.isEmpty()||fromLink(id).mediaId.isEmpty())return null;
        String name=title==null||title.length()>240?"":title.trim();
        return new WatchSnapshot(false,true,"cn.xfangfang.biliduo.jingy",name,id,ep>0?1:part,
                playing,duration>0?Math.min(at,duration):at,duration>0?duration:-1,playing?speed:0,sampled,null);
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
        return new WatchSnapshot(granted,connected,pkg,title,mediaId,page,!ended,
                ended?durationMs:position,durationMs,ended?0:speed,now,origin);
    }
}
