package cn.xiaojing.duo;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import android.view.Gravity;
import android.widget.TextView;
import com.k2fsa.sherpa.onnx.Vad;
import java.util.Arrays;
import java.util.Locale;

/** Offline on-device test. Only synthetic samples reach the real VAD and local decoder. */
public final class SilentReplay extends Activity {
    // Only fixed case IDs, counters and durations. No audio or recognition text.
    private final StringBuilder metrics=new StringBuilder();
    private void log(String value){metrics.append(value).append('\n');}
    private static final int RATE=PcmBridge.RATE, FRAME=PcmBridge.FRAME;
    private volatile boolean stopped;
    private TextView caption;
    private Thread job;

    private enum Expected {
        QUIET("","",""),
        ACK("嗯","好","对呀"),
        GO("你继续说吧","不用停，我还在听呢","好，你接着讲"),
        STOP("暂停","等一下","别说了"),
        FOLLOW("好啊你接着说","嗯，我还在听呢","行你说下去吧"),
        ASK("那个人是谁","我有个问题","你能不能慢点"),
        NEGATE("谁让你继续说的","不是叫你继续讲","我没说过我在听"),
        PAUSE("先停一下","别讲了","请暂停"),
        TURN("换一个","我不想看了","不是，刚刚那个人是谁呀"),
        LONG("我换个问题，前面拿着蓝色雨伞的那个人后来去哪儿了",
             "等一下，我刚才说的和你说的好像完全不是一回事",
             "我想先问问前面那只戴帽子的猫，为什么突然又跑回来了");
        final String[] lines;
        Expected(String... lines){this.lines=lines;}
        boolean matched(Head head,boolean draft){
            boolean paused=head.hold>=0,cut=head.cut>=0;
            switch(this){
            case QUIET:return !paused&&head.calls==0;
            case ACK:return !cut&&(!paused||head.play>=0);
            case STOP:case PAUSE:return cut&&!draft;
            case GO:case FOLLOW:return paused&&!cut&&head.play>=0;
            default:return cut&&draft;
            }
        }
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        caption=new TextView(this);
        caption.setGravity(Gravity.CENTER);
        caption.setBackgroundColor(Color.rgb(25,29,45));
        caption.setTextColor(Color.rgb(255,232,198));
        caption.setTextSize(21);
        caption.setLineSpacing(10,1.15f);
        caption.setText("小鲸的插话练习\n\n点一下，开始无声回放\n只用合成声音，不开麦克风");
        caption.setOnClickListener(v->{
            if(job!=null||stopped)return;
            job=new Thread(this::runCases,"synthetic-stream");
            job.start();
        });
        setContentView(caption);
    }
    @Override protected void onStop(){
        stopped=true;
        super.onStop();
        finish();
    }
    private void show(String text){
        runOnUiThread(()->{if(!stopped)caption.setText(text);});
    }
    private void runCases(){
        long boot=now();
        show("小鲸的插话练习\n\n正在准备本地语音");
        int passed=0,baseline=0,n=0,total=3*Expected.values().length;
        try(PocketVoice voice=new PocketVoice(this);AndroidTrial.LocalAsr decoder=new AndroidTrial.LocalAsr(voice)){
            voice.prepareAsr();
            voice.prepare(102);
            Listen listener=new Listen(this);
            log("ready_ms="+(now()-boot));
            for(int i=0;i<3;i++)for(Expected e:Expected.values()){
                if(stopped)return;
                String text=e.lines[i];
                String tone=new String[]{"倾听","开心","关心"}[i];
                show("小鲸的插话练习  ·  "+(++n)+" / "+total+"\n\n"+(text.isEmpty()?"留一段安静":text));
                short[] audio=text.isEmpty()?new short[RATE*2]:input(voice.synthesize(text,tone,102),voice.sampleRate());
                if(stopped)return;
                // The same waveform with alternating run order reduces warm-cache bias.
                for(int j=0;j<2;j++){
                    if(stopped)return;
                    boolean control=(j+n)%2==0;
                    PcmBridge.Policy policy=control?PcmBridge.Policy.CONFIRM:PcmBridge.Policy.CONVERSE;
                    if(replay(e,i,audio,decoder,listener,policy)){
                        if(control)baseline++;else passed++;
                    }
                }
                Arrays.fill(audio,(short)0);
            }
            if(!stopped){
                log("done="+n+" baseline="+baseline+" passed="+passed+" elapsed_ms="+(now()-boot));
                show("回放结束  ·  "+baseline+" → "+passed+" / "+n+"\n\n点一下退出");
                runOnUiThread(()->caption.setOnClickListener(v->finish()));
            }
        }catch(Exception|LinkageError ex){
            log("failed="+ex.getClass().getSimpleName());
            show("本地语音暂时没准备好");
        }finally{
            File root=getExternalFilesDir(null);
            if(root!=null&&!stopped){
                try(FileOutputStream out=new FileOutputStream(new File(root,"timing.txt"))){
                    out.write(metrics.toString().getBytes(StandardCharsets.US_ASCII));
                }catch(java.io.IOException ex){show("无法保存本轮计时");}
            }
        }
    }

    // A little silence on both sides lets the bridge measure onset and release.
    private static short[] input(float[] src,int rate){
        int len=(int)((long)src.length*RATE/rate);
        short[] dst=new short[len+RATE*2];
        for(int i=0;i<len;i++){
            double pos=(double)i*rate/RATE;
            int a=(int)pos,b=Math.min(src.length-1,a+1);
            double value=src[a]+(src[b]-src[a])*(pos-a);
            dst[i+RATE/2]=(short)Math.round(Math.max(-1,Math.min(1,value))*32767);
        }
        return dst;
    }
    private static long now(){return SystemClock.elapsedRealtime();}
    private static final class Head implements PcmBridge.Player {
        long hold=-1,play=-1,cut=-1;
        volatile long decoded=-1;
        int calls;
        public void pause(){if(hold<0)hold=now();}
        public void resume(){play=now();}
        public void flush(){cut=now();}
    }
    private boolean replay(Expected expected,int index,short[] pcm,AndroidTrial.LocalAsr decoder,Listen listener,PcmBridge.Policy policy){
        Head head=new Head();
        Vad vad=listener.detector();
        if(vad==null)throw new IllegalStateException();
        long start=now(),first=-1,slip=0;
        short[] frame=new short[FRAME];
        try(PcmBridge bridge=new PcmBridge(true,true,true,window->{
            vad.acceptWaveform(window);
            boolean active=vad.isSpeechDetected();
            while(!vad.empty())vad.pop();
            return active;
        },(samples,result)->{
            head.calls++;
            long submitted=now();
            return decoder.submit(samples,words->{
                result.accept(words);
                head.decoded=now()-submitted;
            });
        },SilentReplay::now,head,policy)){
            for(int at=0;at<pcm.length&&!stopped;at+=FRAME){
                int count=Math.min(FRAME,pcm.length-at);
                System.arraycopy(pcm,at,frame,0,count);
                long target=start+1000L*at/RATE;
                SystemClock.sleep(Math.max(0,target-now()));
                slip=Math.max(slip,now()-target);
                if(first<0){
                    long energy=0;
                    for(int j=0;j<count;j++)energy+=(long)frame[j]*frame[j];
                    if(energy>count*107374L)first=target;
                }
                if(bridge.accepting())bridge.samples(frame,count);
                bridge.poll();
                if(!bridge.accepting()&&head.decoded>=0)break;
            }
            if(stopped)return false;
            bridge.poll();
            boolean draft=bridge.localDraft()!=null;
            boolean paused=head.hold>=0,cut=head.cut>=0;
            boolean match=expected.matched(head,draft);
            log(String.format(Locale.ROOT,
                "policy=%s case=%s-%d ok=%b hold_ms=%d cut_ms=%d resume_ms=%d decode_ms=%d calls=%d draft=%b slip_ms=%d",
                policy,expected,index,match,paused&&first>=0?head.hold-first:-1,cut&&first>=0?head.cut-first:-1,
                head.play<0?-1:head.play-head.hold,head.decoded,head.calls,draft,slip));
            return match;
        }finally{vad.release();}
    }
}
