package cn.xiaojing.duo;

/** AIRI-style speech and silence windows in native 16 kHz samples. The fast
 * endpoint is opt-in and requires agreement from both offline recognizers. */
final class VoicePause {
    // OpenSkydive SpeechDetector uses 500 ms. Only an agreed final
    // reading may take that endpoint. Listen.clip needs 400 ms of tail.
    final int checkAfter;
    private final int endAfter;
    VoicePause(){this(false);}
    VoicePause(boolean call){
        checkAfter=(call?400:640)*16;
        endAfter=(call?500:704)*16;
    }
    private int voiced, lastBurst;
    void voice(int samples){voiced+=samples;}
    void burst(int position){lastBurst=position;}
    boolean ready(int count,int last){
        return voiced>=160*16 && count-last>=endAfter && count-lastBurst>=200*16;
    }

    // Return the start of a second reading, never a destructive trim.
    // The first seven frames are the margin supplied by Listen.clip() only
    // when the recording still includes the speaker's potential tail.
    static int afterTail(float[] clip,int overlapMs){
        final int frame=320,lead=7*frame;
        if(overlapMs<=0||clip.length<lead+16000/3||clip.length>6*16000)return 0;
        for(int i=0;i<lead;i++)if(clip[i]!=0)return 0;
        int quiet=0,fallback=0;
        double peak=0;
        int limit=Math.min(clip.length-16000/6,lead+1600*16);
        for(int i=lead;i<=limit;i+=frame){
            double energy=0;
            for(int j=i;j<i+frame;j++)energy+=clip[j]*clip[j];
            energy/=frame;
            int ms=(i-lead)/16;
            // A quiet frame is at least 12 dB below the initial burst.
            if(energy<Math.max(1e-6,peak/16)){
                if(peak==0&&ms>=Math.min(120,overlapMs))break;
                quiet++;
                continue;
            }
            if(peak>0&&quiet>=5&&ms>=overlapMs-40){
                // A short gap inside the speaker's last syllables can precede
                // a much longer silence. Keep up to 160 ms for soft consonants.
                if(quiet>=25)return i-8*frame;
                if(fallback==0)fallback=i-quiet/2*frame;
            }
            if(ms>=Math.min(360,overlapMs+180))break;
            quiet=0;
            peak=Math.max(peak,energy);
        }
        return fallback;
    }

    // A punctuation model can put a full stop right after a conjunction.
    private static final java.util.regex.Pattern UNFINISHED=java.util.regex.Pattern.compile(
        "(?:如果|假如|要是|因为|所以|但是|可是|不过|然后|或者|比如|还没|还没有|先别|不是说|我想问|我想说|我觉得)$");
    private static final java.util.regex.Pattern HESITATION=java.util.regex.Pattern.compile(
        "(?:那个|就是|我是说|我想|我还|我记得|我打算|我希望|这是|等一下|稍等|怎么说呢|嗯+|呃+)(?:啊|呃|嗯|哎)?$");
    private String previous;
    private boolean unfinished;

    // Only the current ending counts. A word that was missing or tentative
    // earlier in the sentence should not hold the mic after a complete reply.
    boolean defer(int count,int last,String preview){
        if(preview==null||preview.isEmpty())return false;
        int gap=count-last;
        // Allow a late syllable to reach Silero, bounded even under steady noise.
        if(gap>=1560*16 && (count-lastBurst>=200*16 || gap>=1840*16))return false;
        if(!preview.equals(previous)){
            previous=preview;
            String words=preview.replaceAll("[\\p{P}\\s]","");
            unfinished=words.endsWith("<unk>") || HESITATION.matcher(words).find()
                    || UNFINISHED.matcher(words.replaceFirst("[啊呃嗯哎]+$","")).find();
        }
        return unfinished;
    }

    static boolean agrees(String live,String checked){
        if(live==null||checked==null||live.isEmpty()||checked.isEmpty())return false;
        // Keep the longer pause for a mid-sentence clause, a single syllable,
        // or a correction that differs even at the last character.
        String finalText=checked.trim();
        if(!finalText.matches(".*[。！？?!]$"))return false;
        String words=finalText.replaceAll("[\\p{P}\\s]","");
        return words.length()>=2&&words.length()<=48&&!UNFINISHED.matcher(words).find()
                &&words.equals(live.replaceAll("[\\p{P}\\s]",""));
    }
}
