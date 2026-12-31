package cn.xiaojing.duo;
import java.util.Arrays;

public final class VoiceCurveCheck {
    static float[] render(String mood,String line,float[] input,int chunk) {
        return render(mood,line,input,chunk,false);
    }
    static float[] render(String mood,String line,float[] input,int chunk,boolean near) {
        return render(new VoiceCurve(24000,1f,mood,line,near),input,chunk);
    }
    static float[] render(VoiceCurve curve,float[] input,int chunk) {
        float[] out=new float[input.length+2400];
        int n=0;
        for(int i=0;i<input.length;i+=chunk)
            n=curve.append(Arrays.copyOfRange(input,i,Math.min(i+chunk,input.length)),out,n);
        for(int i=0;i<n;i++)assert Float.isFinite(out[i])&&Math.abs(out[i])<=.98f;
        assert n>input.length*.94&&n<input.length*1.05;
        return Arrays.copyOf(out,n);
    }

    private static void turn(boolean near,int rate){
        String line="邮箱已经空了，原来信长腿了！";
        int cut=line.indexOf("原来");
        int gap=rate/5;
        float[] input=new float[rate*2+gap];
        for(int i=0;i<input.length;i++)
            if(i<rate||i>=rate+gap)input[i]=.42f*(float)Math.cos(.064*i);
        float[] plain=render(new VoiceCurve(rate,1,"讲解",line,near),input,input.length);
        VoiceCurve marked=new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶");
        float[] next=render(marked,input,input.length);
        // A neutral first phrase stays byte-for-byte intact, through the pause.
        int change=Arrays.mismatch(plain,next);
        assert change>=rate+gap&&change<=rate+gap+rate/100+2:change;
        assert Math.abs(change-marked.turnFrame())<=2;
        assert next.length<plain.length;
        // Changing punctuation must not move the measured onset, even across chunks.
        for(String separator:new String[]{"——","—","--","———"}){
            String text=line.replace("，",separator);
            VoiceCurve dash=new VoiceCurve(rate,1,"讲解",text,near,2,text.indexOf("原来"),"惊讶");
            boolean valid=separator.equals("——");
            assert Arrays.equals(valid?next:plain,render(dash,input,97));
            assert dash.turnFrame()==(valid?marked.turnFrame():-1);
        }
        // A pitched opening shortens the PCM before the second phrase.
        // Its output frame must still locate the first changed sample.
        float[] high=render(new VoiceCurve(rate,1,"惊讶",line,near),input,input.length);
        for(int size:new int[]{97,rate,rate+gap/2,rate+gap}){
            VoiceCurve shifted=new VoiceCurve(rate,1,"惊讶",line,near,2,cut,"关心");
            float[] settle=render(shifted,input,size);
            assert Math.abs(Arrays.mismatch(high,settle)-shifted.turnFrame())<=2;
            assert shifted.turnFrame()<marked.turnFrame();
            assert Arrays.equals(next,render(new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶"),input,size));
            assert Arrays.equals(plain,render(new VoiceCurve(rate,1,"讲解",line,near,3,cut-1,"惊讶"),input,size));
        }
        // Decoder boundaries, a 60 ms stop, and a pause in the first syllable
        // cannot create a turn. A second utterance has no inherited state.
        Arrays.fill(input,.3f);
        Arrays.fill(input,rate/15,rate/4,0f);
        Arrays.fill(input,rate,rate+rate*6/100,0f);
        VoiceCurve continuous=new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶");
        assert Arrays.equals(input,render(continuous,input,rate));
        assert continuous.turnFrame()==-1;
        assert Arrays.equals(input,render(new VoiceCurve(rate,1,"讲解",line,near),input,rate));
        Arrays.fill(input,rate,rate+gap,0f);
        // A single quiet pop can split a real pause into two short stops.
        input[rate+gap/2]=.02f;
        assert !Arrays.equals(input,render(new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶"),input,rate));
        float[] quiet=render(new VoiceCurve(rate,1,"吐槽",line,near,2,cut,"关心"),input,rate+gap/2);
        assert Arrays.equals(quiet,render(new VoiceCurve(rate,1,"吐槽",line,near,2,cut,"关心"),input,97));
        assert quiet[quiet.length-1]<.28f;
        // An ellipsis sometimes gets read straight through. Ignore a gap
        // before the very last word instead of moving the reveal there.
        Arrays.fill(input,.3f);
        Arrays.fill(input,rate*3/2,rate*3/2+gap,0f);
        assert Arrays.equals(input,render(new VoiceCurve(rate,1,"讲解","等等……它真的飞起来了！",near,2,4,"惊讶"),input,97));
    }

    private static void laterBeat(int rate,boolean near){
        String line="再等等，灯还亮着。她回来了！";
        int cut=line.indexOf("她");
        int first=rate*4/5, second=rate*2, rest=rate/4;
        float[] samples=new float[rate*3];
        for(int i=0;i<samples.length;i++)samples[i]=.35f*(float)Math.cos(i*.078);
        Arrays.fill(samples,first,first+rest,0f);
        Arrays.fill(samples,second,second+rest,0f);
        for(boolean merged:new boolean[]{false,true}){
            if(merged)Arrays.fill(samples,first,first+rest,.33f);
            float[] plain=render(new VoiceCurve(rate,1,"讲解",line,near),samples,97);
            float[] acted=render(new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶"),samples,second+rest/2);
            int start=Arrays.mismatch(plain,acted);
            assert start>=second+rest&&start<=second+rest+rate/100+2:start;
            assert Arrays.equals(acted,render(new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶"),samples,97));
        }
        // A tentative question and a listening response share a neutral
        // voice. Only the return from a real break can change that.
        float[] reply=render(new VoiceCurve(rate,1,"思考",line,near,2,cut,"倾听"),samples,97);
        float[] held=render(new VoiceCurve(rate,1,"思考",line,near),samples,97);
        assert Math.abs(Arrays.mismatch(reply,held)-(second+rest))<rate/20;
        // If the decoder swallows the intended pause, the previous comma
        // must not steal the reaction even with a long lead-in of silence.
        Arrays.fill(samples,0,rate/2,0f);
        Arrays.fill(samples,first,first+rest,0f);
        Arrays.fill(samples,second,second+rest,.33f);
        assert Arrays.equals(samples,render(new VoiceCurve(rate,1,"讲解",line,near,2,cut,"惊讶"),samples,97));
        String dash=line.replace("，","——");
        assert Arrays.equals(samples,render(new VoiceCurve(rate,1,"讲解",dash,near,2,dash.indexOf("她"),"惊讶"),samples,97));
    }

    public static void main(String[] args) {
        for(int rate:new int[]{16000,23424,24000,24600,48000}){
            laterBeat(rate,true);
            laterBeat(rate,false);
            turn(true,rate);
            turn(false,rate);
            // A stream can start part-way into the first block. Preserve a
            // late re-entry and a partial final window without its padding.
            float[] streamed=new float[rate];
            int anchor=rate/13,stop=anchor+rate*63/100;
            Arrays.fill(streamed,0,anchor,.4f);
            Arrays.fill(streamed,anchor+rate*8/100,anchor+rate*24/100,.09f);
            Arrays.fill(streamed,anchor+rate*48/100,anchor+rate*56/100,.09f);
            Arrays.fill(streamed,stop,streamed.length,.4f);
            assert VoiceCurve.cadence(streamed,anchor,stop,rate).equals("01100010");
            float[] phrase=new float[rate*3];
            phrase[rate/5]=-.004f;
            phrase[rate*2]=.004f;
            int from=VoiceCurve.start(phrase,phrase.length,rate);
            int until=VoiceCurve.end(phrase,phrase.length,rate);
            assert from>0&&from<=rate/10;
            assert until<phrase.length&&until>rate*2+rate/6;
            assert VoiceCurve.start(phrase,rate,rate)==0;
            assert VoiceCurve.end(phrase,rate,rate)==rate;
            // Never shorten an unpadded word or silence between words.
            phrase[0]=.006f;phrase[phrase.length-1]=-.006f;
            assert VoiceCurve.start(phrase,phrase.length,rate)==0;
            assert VoiceCurve.end(phrase,phrase.length,rate)==phrase.length;
        }
        String line="钥匙找着了……门呢？！";
        // Stronger surprise moves the pitch farther without turning up volume.
        float[] tone=new float[24000];
        for(int i=0;i<tone.length;i++)tone[i]=.3f*(float)Math.cos(.09*i);
        int prior=tone.length;
        for(int intensity:new int[]{1,2,3}){
            float[] heard=render(new VoiceCurve(24000,1,"惊讶","它会动！",false,intensity,0,""),tone,97);
            assert heard.length<prior;
            assert heard[0]==tone[0];
            prior=heard.length;
            if(intensity==2)assert Arrays.equals(heard,render("惊讶","它会动！",tone,97));
        }
        float[] speech=new float[60000];
        for(int i=0;i<speech.length;i++)
            if(i>=2400&&(i<26000||i>=34000))speech[i]=.5f*(float)Math.sin(.08*i);
        assert VoiceCurve.prompt(line).equals("钥匙找着了。门呢？！");
        assert VoiceCurve.prompt("我。……刷子递我一下。").equals("我。……刷子递我一下。");
        assert VoiceCurve.prompt("……0.01 秒？！").equals("零点零一秒？！");
        assert VoiceCurve.prompt("快了1.20秒，距离12.5米。").equals("快了一点二零秒，距离十二点五米。");
        assert VoiceCurve.prompt("温度 0→5→3→8，接着 9 → 10 → 24。")
                .equals("温度 零到五到三到八，接着 九到十到二十四。");
        for(String unchanged:new String[]{"版本 v1.2 和 1.2.3，地址 10.0.0.1。","剩下 1.5，键位 A1→2→3 或 1→2B。",
                "https://game.test/0.01秒?q=1→2","编号 01→02、X7 → 3 → 8、10→12→A3。","先走→再停，计时 0:10.20秒。"})
            assert VoiceCurve.prompt(unchanged).equals(unchanged):unchanged;
        for(String mood:new String[]{"惊讶","开心","关心","吐槽","讲解","倾听","思考"}){
            float[] whole=render(mood,line,speech,speech.length);
            float[] near=render(mood,line,speech,speech.length,true);
            // Splitting the same phrase at arbitrary ONNX boundaries cannot
            // create a gap, a click or a different final duration.
            for(int size:new int[]{1,97,4096,26400}){
                assert Arrays.equals(whole,render(mood,line,speech,size)):mood;
                assert Arrays.equals(near,render(mood,line,speech,size,true)):mood;
            }
            if(mood.equals("讲解"))assert Arrays.equals(near,whole);
            else assert !Arrays.equals(near,whole);
            for(String shortLine:new String[]{"嗯。","在呢。","诶？！"})
                assert Arrays.equals(render(mood,shortLine,speech,4096),render(mood,shortLine,speech,97,true));
            if(mood.equals("讲解")||mood.equals("倾听"))assert Arrays.equals(whole,speech);
            if(mood.equals("惊讶")){
                assert Arrays.mismatch(whole,speech)>=34000;
                assert Arrays.mismatch(near,speech)>=34000;
                assert whole.length<speech.length;
                assert Arrays.mismatch(render(mood,"诶？！",speech,117),speech)<2600;
            }
        }
        // A pause well beyond the first second should still get a local
        // reaction without moving the onset or swallowing any of the gap.
        for(String mood:new String[]{"关心","吐槽","开心"}){
            float[] phrase=new float[84000];
            Arrays.fill(phrase,0,48000,.3f);
            Arrays.fill(phrase,52800,84000,.3f);
            float[] out=render(mood,"说好了，拉钩。",phrase,97,true);
            int start=0;
            while(out[start]>.001f)start++;
            int next=start;
            while(out[next]<.001f)next++;
            assert Math.abs(next-start-4800)<=2:mood;
            assert out[next+1200]>out[start-1200]*1.08f:mood;
        }
        // A three-clause recap crosses multiple decoder blocks. Keep the
        // middle rest, and let the last phrase start with its own emphasis.
        String recap="你说只进来躲一下雨。然后帮老板找到钥匙，又陪他女儿绕了半个村。现在连雨都停了，你还没走出这家小旅馆呢。我还在等你。";
        float[] clauses=new float[132000];
        for(int i:new int[]{0,48000,96000})Arrays.fill(clauses,i,i+36000,.3f);
        assert Arrays.equals(clauses,render("开心",recap,clauses,480));
        float[] heard=render("开心",recap,clauses,480,true);
        assert Arrays.equals(heard,render("开心",recap,clauses,26400,true));
        int starts=0;
        for(int i=1;i<heard.length-1200;i++)if(heard[i-1]<=.2f&&heard[i]>.2f){
            starts++;
            assert heard[i+1200]>heard[i+3]*1.08f:"flat recovery on clause "+(starts+1);
        }
        assert starts==2:"missing pause";
        VoiceCurve c=new VoiceCurve(16000,1.9f,"吐槽","好啊。");
        assert c.append(new float[0],new float[0],0)==0;
        float[] loud=new float[1024]; Arrays.fill(loud,1f);
        render("开心","过了！",loud,192);
        try { c.append(loud,new float[10],0);throw new AssertionError("overflow accepted"); }
        catch(IllegalArgumentException expected){}
        System.out.println("Voice: chunk continuity, measured turns, intensity, late emphasis, gain and neutral PCM passed");
    }
}
