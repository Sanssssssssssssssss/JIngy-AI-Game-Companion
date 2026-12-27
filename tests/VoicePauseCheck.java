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
        System.out.println("PASS speech duration, breath, resumed syllable and recognizer agreement");
    }
}
