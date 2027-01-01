package cn.xiaojing.duo;

/** A moving clip, subtitle revisions and a long utterance on one mic ticket. */
public final class MicTimelineCheck {
    private static WatchMoment scene(int at,int generation,String line){
        return new WatchMoment(false,"茶馆","part1",at,true,generation,
            "掌柜的呢","盯住窗户",at,at,0,"",-1,BiliFeed.caption(line),"","");
    }
    public static void main(String[] args){
        WatchFrames frames=new WatchFrames();
        frames.ready(4000,3);
        WatchMoment opening=scene(21500,1,"我去后院拿把伞");
        WatchMoment fresh=scene(21620,1,"我去后院拿把伞");
        SpeechScene held=SpeechScene.video(frames,opening,3,4000,"a");
        assert held.wantsSample();
        int[] key=new int[80*48];
        for(int i=0;i<key.length;i++)key[i]=((i+i/80)%2==1?750:110);
        frames.retain(new byte[]{7},key,3,4120,fresh);
        SpeechScene pinned=held.withSample(frames,fresh,3,4120);
        assert pinned.video==fresh&&pinned.page.image[0]==7&&pinned.audience==opening;
        assert pinned.atFirstSound(4020)==pinned;
        assert held.withSample(frames,fresh,3,4610)==held;
        assert held.withSample(frames,fresh,4,4120)==held;
        assert held.withSample(new WatchFrames(),fresh,3,4120)==held;
        assert held.withSample(frames,scene(21620,2,"下一幕"),3,4120)==held;
        assert !WatchFrames.timely(opening,scene(24200,1,""),6400,6500);
        assert pinned.relevant("刚才拿了什么",6500);
        pinned.notice(scene(22500,1,"你在屋里等我"));
        pinned.notice(scene(23500,1,"你在屋里等我"));
        pinned.notice(scene(1000,2,"别的片段"));
        String[] echoes={"我去后院拿把伞","你在屋里等我","去后院拿把伞你在屋里等我",
                         "我去后院拿了把伞","我去后院拿伞你在屋里等我","你在屋里等我。"};
        String[] questions={"他要去哪里","我去后院拿把伞是暗号吗","他为什么在屋里等我","你觉得他去哪了",
                             "掌柜的呢","盯住窗户","别的片段","等我"};
        for(String s:echoes)assert pinned.resemblesPlayback(s,6900):s;
        for(String s:questions)assert !pinned.resemblesPlayback(s,6900):s;
        assert !pinned.resemblesPlayback(echoes[0],18000);
        assert !held.resemblesPlayback(echoes[1],6900);
        System.out.println("PASS mic timing, retained audience, rejected late captures, 6 caption echoes and 8 controls");
    }
}
