package cn.xiaojing.duo;

/** Synthetic timestamps are Android elapsedRealtime, never wall time. */
public final class WatchSnapshotCheck {
    private static final String HD="tv.danmaku.bilibilihd";
    private static final String BV="BVab42cd79xy";

    private static void links(){
        String expected="https://www.bilibili.com/video/"+BV+"?p=3";
        for(String input:new String[]{BV+"?p=3",expected,
                "https://m.bilibili.com/video/"+BV+"/?tracking=discard&p=3&t=42#extra",
                "bilibili://video/"+BV+"?p=3&extra=discard"}){
            WatchSnapshot s=WatchSnapshot.fromLink(input);
            assert expected.equals(s.url)&&s.page==3&&BV.equals(s.mediaId):input;
            assert !s.active&&!s.granted&&s.positionMs==-1;
        }
        assert WatchSnapshot.fromLink("bilibili://video/42").mediaId.equals("av42");
        assert WatchSnapshot.fromLink("https://www.bilibili.com/bangumi/play/ep99?p=6")
                .url.equals("https://www.bilibili.com/bangumi/play/ep99");
        assert WatchSnapshot.fromLink("bilibili://bangumi/play/ep345").mediaId.equals("ep345");
        for(String bad:new String[]{null,"","https://cdn.example/path?token=secret",
                "https://bilibili.com.example/video/"+BV,"https://www.bilibili.com@other.example/video/"+BV,
                "https://www.bilibili.com/video/ep12","https://www.bilibili.com/bangumi/play/av3",
                "播放 "+BV,"12345","BVabc","file:///video/"+BV,"javascript:alert(1)"}){
            WatchSnapshot s=WatchSnapshot.fromLink(bad);
            assert s.mediaId.isEmpty()&&s.url.isEmpty():bad;
        }
    }

    private static WatchSnapshot state(boolean playing,long position,float speed,long stamp){
        return WatchSnapshot.player(HD,"一幕",WatchSnapshot.fromLink("ep45"),playing,position,120000,speed,stamp);
    }
    private static void timeline(){
        WatchSnapshot start=state(true,10000,1.5f,2000);
        assert start.at(3000).positionMs==11500;
        assert start.at(4000).positionMs==13000; // repeated polling must not count a delta twice
        WatchSnapshot pause=state(false,13000,1.5f,4000);
        assert pause.at(60000).positionMs==13000&&!pause.playing;
        WatchSnapshot resume=state(true,13000,0.75f,60000);
        assert resume.at(64000).positionMs==16000;
        WatchSnapshot seek=state(true,2500,2,64000);
        assert seek.at(64100).positionMs==2700;
        WatchSnapshot end=seek.at(123000);
        assert end.positionMs==120000&&!end.playing;
        assert state(true,-1,1,50).at(80000).positionMs==-1;
        assert state(true,5000,1,0).at(80000).positionMs==5000;
        assert state(true,1000,1,80000).at(79000).positionMs==1000;
        for(float speed:new float[]{0,-1,Float.NaN,Float.POSITIVE_INFINITY}){
            WatchSnapshot s=state(true,1000,speed,10).at(50000);
            assert !s.playing&&s.positionMs==1000;
        }
    }
    private static void metadata(){
        for(String pkg:new String[]{HD,"tv.danmaku.bili","com.bilibili.app.blue","com.bilibili.app.in"}){
            WatchSnapshot s=WatchSnapshot.player(pkg,"\n空白\t片段\u202E",WatchSnapshot.fromLink(null),true,0,0,1,1);
            assert s.active&&s.playing&&s.title.equals("空白 片段")&&s.mediaId.isEmpty()&&s.durationMs==-1;
        }
        for(String pkg:new String[]{null,"tv.danmaku.bili.other","other.app"}){
            WatchSnapshot s=WatchSnapshot.player(pkg,"私有",WatchSnapshot.fromLink(BV),true,1,1234,1,1);
            assert !s.active&&!s.playing&&s.title.isEmpty()&&s.url.isEmpty()&&s.positionMs==-1;
        }
    }
    private static void source(){
        Object session=new Object();
        WatchSnapshot id=WatchSnapshot.fromLink(BV);
        WatchSnapshot player=WatchSnapshot.player(HD,"白昼",id,true,12000,30000,1.5f,100,session);
        assert player.sameSource(player.at(500));
        assert player.sameSource(WatchSnapshot.player(HD,"黄昏",id,false,13000,30000,1,500,session));
        assert !player.sameSource(WatchSnapshot.player(HD,"白昼",id,true,12000,30000,1,100,new Object()));
        assert !player.sameSource(WatchSnapshot.player("tv.danmaku.bili","白昼",id,true,12000,30000,1,100,session));
        assert !player.sameSource(WatchSnapshot.empty(false,false));
    }
    public static void main(String[] args){
        if(!WatchSnapshotCheck.class.desiredAssertionStatus())throw new IllegalStateException("run with -ea");
        links();timeline();metadata();source();
        System.out.println("PASS canonical media, package isolation, rate, pause, resume, seek, missing clocks and end");
    }
}
