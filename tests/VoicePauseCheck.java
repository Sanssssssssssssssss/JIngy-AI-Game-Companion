package cn.xiaojing.duo;

public final class VoicePauseCheck {
    public static void main(String[] args) {
        VoicePause pause=new VoicePause();
        int window=512,last=32000;
        // A tap is not sustained speech. Six Silero windows are 192 ms.
        pause.voice(3*window);
        assert !pause.ready(last+1200*16,last);
        pause.voice(3*window);
        assert !pause.ready(last+320*16,last);
        assert pause.ready(last+704*16,last);
        // An agreed phone turn can end early. Fresh sound in the gap
        // still wins, even before the VAD has confirmed another syllable.
        VoicePause call=new VoicePause(true);
        call.voice(6*window);
        assert call.ready(last+520*16,last)&&!pause.ready(last+520*16,last);
        call.burst(last+480*16);
        assert !call.ready(last+520*16,last);
        assert !call.ready(last+704*16,last+416*16);
        assert call.ready(last+1100*16,last+416*16);
        // A new sound can precede the next confirmed speech window.
        pause.burst(last+680*16);
        assert !pause.ready(last+704*16,last);
        assert !pause.ready(last+860*16,last+800*16);
        assert pause.ready(last+1600*16,last+800*16);
        assert VoicePause.agrees("你押哪边","你押哪边？");
        assert !VoicePause.agrees("你押哪边","你押哪边，");
        assert !VoicePause.agrees("你押哪边","你押哪边呢？");
        assert !VoicePause.agrees("走东门","走西门。");
        assert !VoicePause.agrees("嗯","嗯。");
        // Both decoders may accept punctuation before the speaker resumes.
        for(String clause:new String[]{"我还没","先等等，因为","我想问","那如果","先别"})
            assert !VoicePause.agrees(clause,clause+"。");
        for(String complete:new String[]{"我还没输","先别动","我想问刚才谁赢了"})
            assert VoicePause.agrees(complete,complete+"？");
        // Agreement can arrive before a hesitant speaker has finished.
        assert VoicePause.agrees("我想","我想。");
        assert pause.defer(last+800*16,last,"我想");
        assert pause.defer(last+1240*16,last,"我想问，嗯……");
        assert !pause.defer(last+1240*16,last,"我想问，谁先走？");
        assert pause.defer(last+1240*16,last,"那 <unk>。");
        assert !pause.defer(last+1240*16,last,"<unk> 已经走了。");
        assert !pause.defer(last+1240*16,last,null);
        assert !pause.defer(last+1240*16,last,"");
        // Once the bounded pause expires even a continuing burst must release.
        assert !pause.defer(last+1560*16,last,"因为");
        pause.burst(last+1540*16);
        assert pause.defer(last+1560*16,last,"因为");
        assert !pause.defer(last+1740*16,last,"因为");
        pause.burst(last+1820*16);
        assert !pause.defer(last+1840*16,last,"因为");
        // A second, confirmed voice window gets a fresh pause.
        assert pause.defer(last+2500*16,last+1750*16,"因为");
        // The narrator pauses between syllables. Split only at the later
        // sustained gap, with pre-roll for quiet consonants. Keep the original.
        int lead=140*16, second=1140*16;
        float[] mixed=new float[lead+2*16000];
        java.util.Arrays.fill(mixed,lead,lead+100*16,.4f);
        java.util.Arrays.fill(mixed,lead+220*16,lead+320*16,.3f);
        java.util.Arrays.fill(mixed,lead+second,mixed.length,.18f);
        int offset=VoicePause.afterTail(mixed,180);
        assert offset>lead+320*16 && offset<=lead+second-100*16;
        assert mixed[lead]==.4f&&mixed[lead+second]==.18f;
        assert VoicePause.afterTail(mixed,0)==0;
        assert VoicePause.afterTail(mixed,-1)==0;
        java.util.Arrays.fill(mixed,lead,mixed.length,.2f);
        assert VoicePause.afterTail(mixed,180)==0;
        java.util.Arrays.fill(mixed,lead,lead+400*16,0);
        assert VoicePause.afterTail(mixed,180)==0;
        System.out.println("PASS speech duration, breath, resumed syllable and recognizer agreement");
    }
}
