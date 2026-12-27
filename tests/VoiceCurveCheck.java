package cn.xiaojing.duo;
import java.util.Arrays;

public final class VoiceCurveCheck {
    static float[] render(String mood,String line,float[] input,int chunk) {
        VoiceCurve curve=new VoiceCurve(24000,1f,mood,line);
        float[] out=new float[input.length+2400];
        int n=0;
        for(int i=0;i<input.length;i+=chunk)
            n=curve.append(Arrays.copyOfRange(input,i,Math.min(i+chunk,input.length)),out,n);
        for(int i=0;i<n;i++)assert Float.isFinite(out[i])&&Math.abs(out[i])<=.98f;
        assert n>input.length*.94&&n<input.length*1.05;
        return Arrays.copyOf(out,n);
    }

    public static void main(String[] args) {
        for(int rate:new int[]{16000,23424,24000,24600,48000}){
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
        float[] speech=new float[60000];
        for(int i=0;i<speech.length;i++)
            if(i>=2400&&(i<26000||i>=34000))speech[i]=.5f*(float)Math.sin(.08*i);
        assert VoiceCurve.prompt(line).equals("钥匙找着了。门呢？！");
        assert VoiceCurve.prompt("我。……刷子递我一下。").equals("我。……刷子递我一下。");
        for(String mood:new String[]{"惊讶","开心","关心","吐槽","讲解","倾听"}){
            float[] whole=render(mood,line,speech,speech.length);
            // Splitting the same phrase at arbitrary ONNX boundaries cannot
            // create a gap, a click or a different final duration.
            for(int size:new int[]{1,97,4096,26400})
                assert Arrays.equals(whole,render(mood,line,speech,size)):mood;
            if(mood.equals("讲解")||mood.equals("倾听"))assert Arrays.equals(whole,speech);
            if(mood.equals("惊讶")){
                assert Arrays.mismatch(whole,speech)>=34000;
                assert whole.length<speech.length;
                assert Arrays.mismatch(render(mood,"诶？！",speech,117),speech)<2600;
            }
        }
        VoiceCurve c=new VoiceCurve(16000,1.9f,"吐槽","好啊。");
        assert c.append(new float[0],new float[0],0)==0;
        float[] loud=new float[1024]; Arrays.fill(loud,1f);
        render("开心","过了！",loud,192);
        try { c.append(loud,new float[10],0);throw new AssertionError("overflow accepted"); }
        catch(IllegalArgumentException expected){}
        System.out.println("Voice: chunk continuity, late emphasis, gain and neutral PCM passed");
    }
}
