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
