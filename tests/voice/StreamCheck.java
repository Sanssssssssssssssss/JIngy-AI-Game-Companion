package cn.xiaojing.duo;

import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Desktop JVM with -ea, android.jar and ONNX Runtime. Pass the Hojo model directory.
 *  Synthesize in memory only. No audio device, recorded speech or saved PCM. */
public final class StreamCheck {
    // Synthetic marginal supply: 720 ms of audio per block, with progressively
    // slower production. Include start trimming and a little scheduling jitter.
    private static int margin(int waitMs) {
        int buffered=1160-55+waitMs;
        int worst=buffered;
        for(int delay=740;delay<=850;delay+=10) {
            buffered-=delay;
            worst=Math.min(worst,buffered);
            buffered+=720;
        }
        return worst;
    }

    public static void main(String[] args) throws Exception {
        int normal=Speech.reserveMs(58,820,27840,24000);
        int slow=Speech.reserveMs(58,1250,27840,24000);
        int fast=Speech.reserveMs(58,470,27840,24000);
        int middle=Speech.reserveMs(58,720,27840,24000);
        assert fast==0 && fast<middle && middle<normal;
        assert normal==240 && margin(normal)<0;
        assert slow<=600 && margin(slow)>0;
        assert Speech.reserveMs(26,1250,23040,24000)==0;
        assert Speech.reserveMs(30,1250,27840,24000)==normal;
        Path models=Paths.get(args[0]).toRealPath();
        for(String line:new String[]{"鲸".repeat(90),"鲸".repeat(91),"🐳".repeat(120),
                "她说「前方是码头，不是港口。」".repeat(12),"HP".repeat(110)}){
            List<String> phrases=HojoVoice.phrases(line);
            assert String.join("",phrases).equals(line);
            assert (phrases.size()==1)==(line.length()<=90);
            for(String s:phrases){
                assert !s.isEmpty()&&s.length()<=90;
                assert !Character.isLowSurrogate(s.charAt(0))&&!Character.isHighSurrogate(s.charAt(s.length()-1));
            }
        }
        String text="桌上放着的三种纸看上去差不多，只有中间那张浸过油，光能透过去，所以摆在窗边就能看到里面的花纹。";
        try(HojoVoice voice=new HojoVoice(name->{
            Path file=models.resolve(name);
            if(name.equals("hojo_zh_f_01.bin")&&args.length>1)file=Paths.get(args[1]);
            try(FileChannel input=FileChannel.open(file)) {
                return input.map(FileChannel.MapMode.READ_ONLY,0,input.size());
            }
        },3)) {
            List<float[]> reference=new ArrayList<>(),blocks=new ArrayList<>();
            voice.stream(text,104,()->true,reference::add);
            assert reference.size()>=4 && reference.get(0).length==58*480;
            AtomicBoolean active=new AtomicBoolean(true);
            AtomicInteger calls=new AtomicInteger();
            voice.stream(text,104,active::get,pcm->{
                if(calls.incrementAndGet()==2)active.set(false);
            },true);
            assert calls.get()==2;

            RuntimeException failure=new IllegalStateException("sink failed");
            try {
                voice.stream(text,104,()->true,pcm->{
                    if(calls.incrementAndGet()==4)throw failure;
                },true);
                throw new AssertionError("lost render exception");
            } catch(RuntimeException e) { assert e==failure; }

            // Reuse the same speaker immediately. A late callback from either
            // interrupted sentence would change the count or corrupt the PCM.
            if(args.length>1){
                String longLine=text.repeat(3);
                List<float[]> phrase=new ArrayList<>();
                voice.stream(HojoVoice.phrases(longLine).get(0),105,()->true,phrase::add,true);
                active.set(true);
                AtomicInteger delivered=new AtomicInteger();
                voice.stream(longLine,105,active::get,pcm->{
                    int index=delivered.getAndIncrement();
                    if(index<phrase.size())assert Arrays.equals(pcm,phrase.get(index));
                    else active.set(false);
                },true);
                assert delivered.get()==phrase.size()+1;
            }
            voice.stream(text,104,()->true,blocks::add,true);
            assert calls.get()==4 && blocks.size()==reference.size();
            for(int i=0;i<blocks.size();i++)
                assert Arrays.equals(blocks.get(i),reference.get(i)) : i;
            blocks.clear();
            voice.aside("今天看起来晴天，又像是阴天。",()->true,blocks::add);
            assert blocks.get(0).length==48*480;
            // A 48-token first block and its completed sentence should
            // start on the same sample, even for a quiet first consonant.
            int rate=HojoVoice.RATE, first=blocks.get(0).length;
            float[] phrase=new float[rate*2];
            phrase[rate/8]=-.004f;
            int edge=VoiceCurve.start(phrase,first,rate,rate*4/5);
            assert edge>0 && edge==VoiceCurve.start(phrase,phrase.length,rate);
            assert rate/8-edge>=rate*65/1000;
            assert VoiceCurve.start(phrase,rate/2,rate,rate*4/5)==0;
            phrase[0]=.004f;
            assert VoiceCurve.start(phrase,first,rate,rate*4/5)==0;
        }
        System.out.println("PASS reserve, block order, PCM, cancellation, render failure and short aside");
    }
}
