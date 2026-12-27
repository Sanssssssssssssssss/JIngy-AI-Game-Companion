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

    static boolean agrees(String live,String checked){
        if(live==null||checked==null||live.isEmpty()||checked.isEmpty())return false;
        // Keep the longer pause for a mid-sentence clause, a single syllable,
        // or a correction that differs even at the last character.
        String finalText=checked.trim();
        if(!finalText.matches(".*[。！？?!]$"))return false;
        String words=finalText.replaceAll("[\\p{P}\\s]","");
        return words.length()>=2&&words.length()<=48&&words.equals(live.replaceAll("[\\p{P}\\s]",""));
    }
}
