package cn.xiaojing.duo;

/** One continuous, small change of pitch and tempo per reaction. The audio
 * thread reads the resulting PCM for both the clock and the mouth. */
final class VoiceCurve {
    private final float gain, lift, settle;
    private final int rate, waitForPause, block;
    private int elapsed=-1, silence, count;
    private double phase, step=1;
    private float previous;

    VoiceCurve(int rate,float gain,String mood,String text){
        this.rate=rate;
        this.gain=gain*("关心".equals(mood) ? .91f : 1f);
        block=Math.max(1,rate/200);
        int delay=0;
        switch(mood){
            case "惊讶":
                lift=.068f;settle=-.015f;
                // Save a late exclamation for the voice after the ellipsis.
                int pause=text.indexOf('…');
                if(pause>=3)delay=Math.min(1100,pause*100);
                break;
            case "吐槽": lift=-.028f;settle=.017f;break;
            case "开心": lift=.034f;settle=-.005f;break;
            case "关心": lift=-.021f;settle=0;break;
            default: lift=settle=0;
        }
        waitForPause=delay==0?0:rate*delay/1000;
    }

    // This voice often reads an ellipsis straight through. Give the
    // synthesizer a real sentence break while preserving the caption.
    static String prompt(String text){
        return text.replaceAll("(?<=[^。？！!?，, …])…{2,}(?=[^。？！!?，, …])","。");
    }

    // A streaming linear interpolator. Keep the fractional source position
    // across ONNX chunks, including a chunk ending inside a quiet interval.
    int append(float[] samples,float[] out,int offset){
        if(lift==0){
            if(samples.length>out.length-offset)throw new IllegalArgumentException();
            for(float v:samples)out[offset++]=limit(v);
            return offset;
        }
        for(float v:samples){
            if(Math.abs(v)>.012f){
                if(elapsed<0&&(waitForPause==0||count>=waitForPause&&silence>=rate/11))elapsed=0;
                silence=0;
            }else silence++;
            if(elapsed>=0){
                if(elapsed%block==0){
                    float ms=elapsed*1000f/rate;
                    float t=Math.max(0,Math.min(1,(ms-95)/410));
                    step=1+(lift+(settle-lift)*t*t*(3-2*t))*Math.max(0,Math.min(1,(1100-ms)/480));
                }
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
    // Locate only the outside edges. Keep the first consonant, release and
    // every internal pause, including a long silence across a chunk boundary.
    static int start(float[] pcm,int frames,int rate){
        if(frames<=rate)return 0;
        int margin=rate*65/1000,edge=0;
        while(edge<margin+rate/10&&Math.abs(pcm[edge])<.003f)edge++;
        return Math.max(0,edge-margin);
    }

    static int end(float[] pcm,int frames,int rate){
        if(frames<=rate)return frames;
        int margin=rate*175/1000,edge=frames;
        while(edge>frames-rate/2&&Math.abs(pcm[edge-1])<.003f)edge--;
        return Math.min(frames,edge+margin);
    }

    private float limit(float sample){return Math.max(-.98f,Math.min(.98f,sample*gain));}
}
