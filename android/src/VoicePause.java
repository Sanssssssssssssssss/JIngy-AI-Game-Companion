package cn.xiaojing.duo;

/** AIRI-style speech and silence windows in native 16 kHz samples. The fast
 * endpoint is opt-in and requires agreement from both offline recognizers. */
final class VoicePause {
    private int voiced, lastBurst;
    void voice(int samples){voiced+=samples;}
    void burst(int position){lastBurst=position;}
    boolean ready(int count,int last){
        return voiced>=160*16 && count-last>=704*16 && count-lastBurst>=200*16;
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
    // Give an unfinished clause the ordinary pause before closing the mic.
    private static final java.util.regex.Pattern UNFINISHED=java.util.regex.Pattern.compile(
        "(?:如果|假如|要是|因为|所以|但是|可是|不过|然后|或者|比如|还没|还没有|先别|不是说|我想问|我想说|我觉得)$");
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
