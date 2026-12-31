package cn.xiaojing.duo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The audio thread reads the resulting PCM for both the clock and the mouth. */
final class VoiceCurve {
    private final float baseGain, emphasis;
    private float gain, lift, settle;
    private final int rate, block;
    private final boolean close, flat;
    private boolean listen, soft, thinking, tease, nasal;
    private int waitForPause, first=-1, voicedUntil, earliest, latest;
    private volatile int turnFrame=-1;
    private double energy;
    private String tail;
    private int breaths, priorRest;
    private boolean quietTurn;
    private float level=1, slope;
    private int elapsed=-1, silence, count;
    private double phase, step=1;
    private float previous;

    static int playbackRate(int base,boolean expressive,String mood){
        float color=expressive?1f:1.045f;
        if("开心".equals(mood))color+=.025f;
        else if("关心".equals(mood))color-=.024f;
        else if("吐槽".equals(mood))color+=.012f;
        return Math.round(base*color);
    }

    VoiceCurve(int rate,float gain,String mood,String text){
        this(rate,gain,mood,text,false);
    }

    VoiceCurve(int rate,float gain,String mood,String text,boolean near){
        this(rate,gain,mood,text,near,2,0,"");
    }
    VoiceCurve(int rate,float gain,String mood,String text,boolean near,int intensity,int cut,String next){
        if(mood==null||(!near&&text.length()>52))mood="";
        this.rate=rate;
        baseGain=gain;
        emphasis=intensity==1?.64f:intensity==3?1.22f:1f;
        block=Math.max(1,rate/200);
        // Preserve one-word interjections and spoken instructions. A new
        // speaker choice can be switched off without changing the original PCM.
        close=near&&text.codePoints().filter(Character::isLetter).limit(4).count()>=4;
        String pauses=cut>0&&text.contains("——")?text.replaceAll("(?<!—)——(?!—)","……"):text;
        if(!mood.isEmpty()&&cut>0&&cut<text.length()&&text.length()<=52&&
                "，。！？…；,!?;".indexOf(pauses.charAt(cut-1))>=0&&Character.isLetterOrDigit(text.codePointAt(cut))&&
                next!=null&&next.length()==2&&!mood.equals(next)&&next.matches("倾听|思考|讲解|吐槽|关心|开心|惊讶")){
            // Reject a little catch in the first word or a much later pause.
            String prefix=pauses.substring(0,cut);
            int chars=(int)prefix.codePoints().filter(Character::isLetterOrDigit).count();
            if(chars>0){
                // Hojo can skip one comma or breathe twice within a clause.
                // For a later Mandarin beat, allow up to six syllables per
                // second. Don't count an earlier rest as spoken syllables.
                boolean later=prefix.matches(".*[，。！？…；、,!?;].*\\p{L}.*");
                earliest=later?rate*chars/6:rate*chars*70/1000;
                priorRest=later?rate*128/1000:0;
                quietTurn=!near&&mood.matches("倾听|思考")&&next.matches("倾听|思考")
                    &&text.codePoints().filter(Character::isLetter).limit(4).count()>=4;
                latest=(int)(rate*(420L*chars+350)/1000);
                tail=next;
            }
        }
        shape(mood,text);
        // Keep one interpolator across the turn, even if one side is neutral.
        flat=lift==0&&tail==null;
    }

    private void shape(String mood,String text){
        gain=baseGain*("关心".equals(mood) ? .91f : 1f);
        listen=close&&"倾听".equals(mood);
        soft=close&&"关心".equals(mood);
        thinking=close&&"思考".equals(mood);
        tease=close&&"吐槽".equals(mood);
        // Leave the model's short nasal sound alone up to its first breath.
        nasal=(soft||listen)&&text.matches("^[嗯唔][，,。？！!?…].*");
        int delay=0;
        switch(mood){
            case "惊讶":
                lift=close?.081f:.068f;settle=-.015f;
                // Save a late exclamation for the voice after the ellipsis.
                int pause=text.indexOf('…');
                if(tail==null&&pause>=3)delay=Math.min(1100,pause*100);
                break;
            case "吐槽": lift=close?.041f:-.028f;settle=close?-.019f:.017f;break;
            case "开心": lift=close?.063f:.034f;settle=close?-.016f:-.005f;break;
            case "关心": lift=close?.016f:-.021f;settle=close?-.028f:0;break;
            case "倾听": lift=listen?.036f:0;settle=listen?-.021f:0;break;
            case "思考": lift=thinking?-.045f:0;settle=thinking?.026f:0;break;
            default: lift=settle=0;
        }
        waitForPause=delay==0?0:rate*delay/1000;
    }

    // Update at 200 Hz. A short attack and a quieter landing follow the
    // phrase, not the number of characters or the decoder's chunk size.
    private void contour(){
        slope=(1-level)/block;
        if(lift==0)return;
        float ms=elapsed*1000f/rate;
        float t=Math.max(0,Math.min(1,(ms-95)/410));
        float fade=Math.max(0,Math.min(1,(1100-ms)/480));
        float start=lift, end=settle;
        if(nasal&&breaths==0){
            start=soft?-.021f:0;
            end=0;
        }else if(close){
            if(breaths>0){
                if(tease){start=-.012f;end=0;}
                else if(thinking){start=.042f;end=-.008f;}
                else if(soft||listen){start=.007f;end=-.046f;}
                else start*=.68f;
                // Longer recaps use a gentler reset on subsequent clauses.
                if(breaths>1){start*=.55f;end*=.55f;}
            }
            float floor=soft?.79f:listen?.84f:.9f;
            float peak=soft||listen?.96f:1.04f;
            float target=floor+(peak-floor)*fade*(1-t*.7f);
            slope=(target-level)/block;
        }
        step=1+(start+(end-start)*t*t*(3-2*t))*fade*emphasis;
    }

    int turnFrame(){return turnFrame;}

    // Follow the mouth's energy threshold in 10 ms windows, across decoder
    // chunks. Judge the breath at re-entry without holding back any samples.
    private void listenForTurn(float sample,int offset){
        energy+=sample*sample;
        int window=block*2;
        if((count+1)%window!=0)return;
        boolean audible=energy>=.007*.007*window;
        energy=0;
        if(!audible)return;
        int from=count+1-window;
        if(first<0)first=from;
        int before=voicedUntil-first;
        boolean pause=voicedUntil>0&&from-voicedUntil>=rate*128/1000;
        if(before>latest)tail=null;
        else if(pause&&before<earliest){
            // Count one confirmed breath at most. A second dip may be a
            // consonant, or two clauses may have run together.
            earliest+=priorRest;
            priorRest=0;
        }else if(pause){
            float prior=gain*level;
            shape(tail,"");
            // The interpolator changes the output length. The playback
            // clock follows its write offset, not the decoder's sample count.
            turnFrame=offset;
            // A small pickup distinguishes two otherwise level deliveries.
            // Keep the entire first clause and solo neutral lines untouched.
            if(quietTurn){
                lift="思考".equals(tail)?-.024f:.019f;
                settle=-lift*.5f;
            }
            tail=null;
            elapsed=breaths=silence=0;
            // Ease into the new level. Keep the interpolator's phase and
            // previous sample so the pitch change cannot splice the sound.
            level=gain==0?1:prior/gain;
            step=1;
        }
        voicedUntil=count+1;
    }

    // Only read short quantities with an explicit unit or a complete number
    // sequence. Leave bare decimals, versions, URLs and identifiers alone.
    private static final String DIGITS="零一二三四五六七八九", SMALL="[1-9]?[0-9]";
    private static final Pattern QUANTITY=Pattern.compile(
            "(?<![A-Za-z0-9_./:@?&=%#+→-])(?:"+
            "(?:^…{2,} *)?("+SMALL+")\\.([0-9]+) *(?=毫秒|秒|分钟|小时|厘米|毫米|米|公里|度|倍|克|千克|公斤|元)"+
            "|"+SMALL+"(?: *→ *"+SMALL+")+(?![A-Za-z0-9_./:@?&=%#+-]| *→))");

    private static String number(String value){
        int n=Integer.parseInt(value);
        if(n<10)return String.valueOf(DIGITS.charAt(n));
        String tens=n<20?"十":DIGITS.charAt(n/10)+"十";
        return n%10==0?tens:tens+DIGITS.charAt(n%10);
    }

    private static String quantities(String text){
        Matcher m=QUANTITY.matcher(text);
        StringBuffer spoken=new StringBuffer();
        while(m.find()){
            if(text.substring(0,m.start()).trim().endsWith("→"))continue;
            StringBuilder words=new StringBuilder();
            if(m.group(2)!=null){
                words.append(number(m.group(1))).append('点');
                for(char digit:m.group(2).toCharArray())words.append(DIGITS.charAt(digit-'0'));
            }else for(String step:m.group().split(" *→ *")){
                if(words.length()>0)words.append('到');
                words.append(number(step));
            }
            m.appendReplacement(spoken,words.toString());
        }
        return m.appendTail(spoken).toString();
    }

    // This voice often reads an ellipsis straight through. Give the
    // synthesizer a real sentence break while preserving the caption.
    static String prompt(String text){
        if(text.indexOf('.')>=0||text.indexOf('→')>=0)text=quantities(text);
        // Hojo's vocabulary has Chinese corners and commas. Curly quotes
        // and each half of a long dash would otherwise become unknown IDs.
        text=text.replace('“','「').replace('”','」').replaceAll("—+","，");
        // This model can voice the doubled nasal as unrelated words.
        // Separate the syllables in its input only. Preserve questions.
        if(text.matches("^嗯嗯(?:[，,。！!].*)?$"))text="嗯，"+text.substring(1);
        return text.replaceAll("(?<=[^。？！!?，, …])…{2,}(?=[^。？！!?，, …])","。");
    }

    // A streaming linear interpolator. Keep the fractional source position
    // across ONNX chunks, including a chunk ending inside a quiet interval.
    int append(float[] samples,float[] out,int offset){
        if(flat){
            if(samples.length>out.length-offset)throw new IllegalArgumentException();
            for(float v:samples)out[offset++]=limit(v);
            return offset;
        }
        for(float v:samples){
            if(tail!=null)listenForTurn(v,offset);
            if(Math.abs(v)>.012f){
                if(elapsed<0&&(waitForPause==0||count>=waitForPause&&silence>=rate/11))elapsed=0;
                // The first breath can be short. Later clauses need a longer
                // break and at least a second of speech to avoid a sing-song loop.
                else if(close&&breaths<3&&waitForPause==0&&
                        (breaths==0?elapsed>=rate/4&&silence>=rate/9:elapsed-silence>=rate&&silence>=rate/6)){
                    breaths++;
                    elapsed=0;
                }
                silence=0;
            }else silence++;
            if(elapsed>=0){
                if(elapsed%block==0)contour();
                level+=slope;
                elapsed++;
            }
            if(count++==0)phase=1;
            while(phase<=1){
                if(offset>=out.length)throw new IllegalArgumentException();
                out[offset++]=limit(phase==1?v:previous+(v-previous)*(float)phase);
                phase+=step;
            }
            phase-=1;
            previous=v;
        }
        return offset;
    }
    // 80 ms voiced windows, using the same threshold as the live mouth.
    static String cadence(float[] pcm,int start,int limit,int rate){
        StringBuilder beats=new StringBuilder();
        for(int from=start,i=1;from<limit;i++){
            int end=Math.min(limit,start+(int)(i*80L*rate/1000));
            double energy=0;
            for(int j=from;j<end;j++)energy+=pcm[j]*pcm[j];
            beats.append(energy>=.007*.007*(end-from)?'1':'0');
            from=end;
        }
        return beats.toString();
    }

    // Locate only the outside edges. Keep the first consonant, release and
    // every internal pause, including a long silence across a chunk boundary.
    static int start(float[] pcm,int frames,int rate){
        return start(pcm,frames,rate,rate);
    }
    // A short streaming block may contain less than a second of audio.
    // Use the same leading edge on that block and the complete utterance.
    static int start(float[] pcm,int frames,int rate,int prebuffer){
        int margin=rate*65/1000,edge=0;
        if(frames<=prebuffer||frames<margin+rate/10)return 0;
        while(edge<margin+rate/10&&Math.abs(pcm[edge])<.003f)edge++;
        return Math.max(0,edge-margin);
    }

    static int end(float[] pcm,int frames,int rate){
        if(frames<=rate)return frames;
        int margin=rate*175/1000,edge=frames;
        while(edge>frames-rate/2&&Math.abs(pcm[edge-1])<.003f)edge--;
        return Math.min(frames,edge+margin);
    }

    private float limit(float sample){return Math.max(-.98f,Math.min(.98f,sample*gain*level));}
}
