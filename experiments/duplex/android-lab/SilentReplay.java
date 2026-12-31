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
    private boolean early,busyTest,handoff,media,onset;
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
             "我想先问问前面那只戴帽子的猫，为什么突然又跑回来了"),
        SHORT("好的","嗯嗯","行啊"),
        GAP("好","好的","嗯"),
        SLOW("嗯","好","对呀");
        final String[] lines;
        Expected(String... lines){this.lines=lines;}
        boolean matched(Head head,boolean draft){
            boolean paused=head.hold>=0,cut=head.cut>=0;
            switch(this){
            case QUIET:return !paused&&head.calls==0;
            case ACK:case SHORT:case SLOW:return !cut&&(!paused||head.play>=0);
            case STOP:case PAUSE:return cut&&!draft;
            case GO:case FOLLOW:return paused&&!cut&&head.play>=0;
            default:return cut&&draft;
            }
        }
    }
    private static final Expected[] ORIGINAL={Expected.QUIET,Expected.ACK,Expected.GO,Expected.STOP,
        Expected.FOLLOW,Expected.ASK,Expected.NEGATE,Expected.PAUSE,Expected.TURN,Expected.LONG};
    private static final Expected[] BUSY={Expected.STOP,Expected.PAUSE,Expected.ASK,Expected.TURN,
        Expected.GO,Expected.GAP,Expected.NEGATE};
    private static final int[] GAP_MS={320,480,560};
    private int gapMs(int index){return busyTest&&index==0?820:GAP_MS[index];}
    private static final String QUESTION="我有个问题，前面为什么要跳过去";
    // Keep the opening polarity and the end of the question independently measurable.
    private static final String[][] QUESTIONS={
        {"不要","直接告诉我答案，我想先知道这条路通向","哪里"},
        {"不是","让你再说一遍，我想知道刚才拿走钥匙的人是","谁"},
        {"别","急着往下讲，我想看看刚才那个人藏起来的","东西"},
        {"刚才","他把那封信放回桌上之后，又跑出去找谁","帮忙"},
        {"我想","知道那个一直站在门口的人最后有没有","回家"},
        {"等一下","我们第一次到这个车站的时候是不是见过那只","小猫"}
    };

    // First six IDs match handoff. The rest pair similar openings with the
    // same context, then cover conversational requests of different lengths.
    private static final String[][] MORE_ONSETS={
        {"博士","让你再说一遍，我想知道刚才拿走钥匙的人是","谁"},
        {"博士","叫我回去拿药，我得先把这扇门推开才能","出去"},
        {"不是","叫我回去拿药，我得先把这扇门推开才能","出去"},
        {"不是","让我去找那个戴帽子的人，他现在还在山脚","下吗"},
        {"博士","让我去找那个戴帽子的人，他现在还在山脚","下吗"},
        {"不许","把这把钥匙交给他们，这是船长出发前亲口","说的"},
        {"必须","把这把钥匙交给他们，这是船长出发前亲口","说的"},
        {"必须","等他回来再出发，这是最后一个任务的要","求吗"},
        {"不许","等他回来再出发，这是最后一个任务的要","求吗"},
        {"别停","，我想先把刚才那个故事的结局看完再做","选择"},
        {"别听","，我想先把刚才那个故事的结局看完再做","选择"},
        {"别听","，前面那个人好像又在拿同一个理由骗","我们"},
        {"别停","，前面那个人好像又在拿同一个理由骗","我们"},
        {"刚刚","那两个人说的是同一个","地方吗"},
        {"等等","，我还没看清门口写的","什么"},
        {"不用","再往回走了，你接着","讲吧"},
        {"一下子","说得太快了，我没","听清"},
        {"怎么","又回到原来的","车站了"}
    };
    private static final int ONSETS=QUESTIONS.length+MORE_ONSETS.length;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        caption=new TextView(this);
        caption.setGravity(Gravity.CENTER);
        caption.setBackgroundColor(Color.rgb(25,29,45));
        caption.setTextColor(Color.rgb(255,232,198));
        caption.setTextSize(21);
        caption.setLineSpacing(10,1.15f);
        caption.setText("小鲸的插话练习\n\n点一下，开始无声回放\n只用合成声音，不开麦克风");
        String suite=getIntent().getStringExtra("suite");
        media="media".equals(suite);
        handoff="handoff".equals(suite);
        onset="onset".equals(suite);
        busyTest="busy".equals(suite);
        early=busyTest||"early_ack".equals(suite);
        caption.setOnClickListener(v->startReplay());
        setContentView(caption);
        if(media||early||handoff||onset)caption.post(this::startReplay);
    }
    private void startReplay(){
        if(job!=null||stopped)return;
        caption.setKeepScreenOn(true);
        job=new Thread(this::runCases,"synthetic-stream");
        job.start();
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
        Expected[] cases=media?new Expected[]{Expected.STOP,Expected.LONG,Expected.ASK,Expected.PAUSE,Expected.ACK,Expected.TURN}:busyTest?BUSY:early?Expected.values():ORIGINAL;
        int rounds=busyTest?2:3;
        int passed=0,baseline=0,n=0,total=rounds*cases.length;
        if(early||handoff||media||onset){
            String suite=onset?"onset pairs="+ONSETS:media?"media pairs="+total:handoff?"handoff cases="+QUESTIONS.length:(busyTest?"busy":"early_ack")+" pairs="+total;
            log("suite="+suite+" run_ms="+boot);
            save();
        }
        try(PocketVoice voice=new PocketVoice(this);AndroidTrial.LocalAsr decoder=new AndroidTrial.LocalAsr(voice)){
            voice.prepareAsr();
            voice.prepare(102);
            Listen listener=new Listen(this);
            log("ready_ms="+(now()-boot));
            if(onset){
                runOnsets(boot,voice,listener);
                return;
            }
            if(handoff){
                runHandoffs(boot,voice,decoder,listener);
                return;
            }
            for(int i=0;i<rounds;i++)for(Expected e:cases){
                if(stopped)return;
                String text=e.lines[i];
                String tone=new String[]{"倾听","开心","关心"}[i];
                String label=e==Expected.GAP?text+"……"+QUESTION:text;
                show("小鲸的插话练习  ·  "+(++n)+" / "+total+"\n\n"+(label.isEmpty()?"留一段安静":label));
                short[] audio=fixture(voice,e,i,tone);
                if(stopped)return;
                // The same waveform with alternating run order reduces warm-cache bias.
                for(int j=0;j<2;j++){
                    if(stopped)return;
                    boolean control=(j+n)%2==0;
                    PcmBridge.Policy policy=early?(control?PcmBridge.Policy.CONVERSE:PcmBridge.Policy.EARLY_ACK)
                        :(control?PcmBridge.Policy.CONFIRM:PcmBridge.Policy.CONVERSE);
                    if(replay(e,i,j+1,audio,decoder,listener,media?PcmBridge.Policy.EARLY_ACK:policy,control)){
                        if(control)baseline++;else passed++;
                    }
                }
                Arrays.fill(audio,(short)0);
                if(early&&!stopped)save();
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
            if(!stopped)save();
            runOnUiThread(()->caption.setKeepScreenOn(false));
        }
    }
    private void save(){
        File root=getExternalFilesDir(null);
        if(root==null){show("无法保存本轮计时");return;}
        String file=onset?"timing-onset.txt":media?"timing-media.txt":handoff?"timing-handoff.txt":busyTest?"timing-busy.txt":early?"timing-early.txt":"timing.txt";
        try(FileOutputStream out=new FileOutputStream(new File(root,file))){
            out.write(metrics.toString().getBytes(StandardCharsets.US_ASCII));
        }catch(java.io.IOException ex){show("无法保存本轮计时");}
    }
    private static String letters(String s){return s.replaceAll("[\\p{P}\\s]","");}

    // Stop at the bridge's first endpoint. Decode both copies outside the
    // permission lock and outside the time limits of live playback.
    private void runOnsets(long boot,PocketVoice voice,Listen listener)throws Exception{
        int[] hits=new int[2];
        for(int i=0;i<ONSETS&&!stopped;i++){
            String[] parts=i<QUESTIONS.length?QUESTIONS[i]:MORE_ONSETS[i-QUESTIONS.length];
            String line=String.join("",parts);
            show("句首听写对照  ·  "+(i+1)+" / "+ONSETS);
            short[] source=input(voice.synthesize(line,"倾听",102),voice.sampleRate());
            short[] frame=new short[FRAME];
            float[][] clip=new float[1][];
            Vad vad=listener.detector();
            if(vad==null)throw new IllegalStateException();
            try(PcmBridge bridge=new PcmBridge(true,true,true,window->{
                vad.acceptWaveform(window);
                boolean active=vad.isSpeechDetected();
                while(!vad.empty())vad.pop();
                return active;
            },(pcm,done)->{clip[0]=pcm;return true;},SilentReplay::now,new Head(),PcmBridge.Policy.CONFIRM)){
                int at=0;
                while(!stopped&&at<source.length&&clip[0]==null&&bridge.accepting()){
                    int n=Math.min(FRAME,source.length-at);
                    System.arraycopy(source,at,frame,0,n);
                    at+=n;
                    bridge.samples(frame,n);
                    bridge.poll();
                }
                if(stopped)return;
                float[] pcm=clip[0];
                int end=at-at%512,start=pcm==null?end:end-pcm.length;
                boolean whole=pcm!=null&&start>=0;
                for(int j=0;whole&&j<source.length;j++)
                    whole=j<start||j>=end?Math.abs((int)source[j])<656:pcm[j-start]==source[j]/32768f;
                int lead=0;
                while(pcm!=null&&lead<pcm.length&&Math.abs(pcm[lead])<.00005f)lead++;
                for(int order=0;order<2;order++){
                    if(stopped)return;
                    int side=(i+order)%2;
                    int skip=side==0?0:Math.max(0,lead-RATE*120/1000);
                    float[] sample=skip==0?pcm:Arrays.copyOfRange(pcm,skip,pcm.length);
                    long begin=now();
                    String words="";
                    try{if(sample!=null)words=letters(voice.recognize(sample));}
                    catch(PocketVoice.AsrFailure unavailable){/* score both empty and rejected decodes as misses */}
                    finally{if(skip>0)Arrays.fill(sample,0f);}
                    boolean exact=words.equals(letters(line));
                    if(exact)hits[side]++;
                    log(String.format(Locale.ROOT,
                        "case=%d mode=%s whole_pcm=%b lead=%d removed=%d decoded=%b prefix=%b suffix=%b exact=%b decode_ms=%d",
                        i,side==0?"raw":"lead120",whole,lead,skip,!words.isEmpty(),
                        words.startsWith(parts[0]),words.endsWith(parts[2]),exact,now()-begin));
                }
                save();
            }finally{
                vad.release();
                Arrays.fill(source,(short)0);
                Arrays.fill(frame,(short)0);
                if(clip[0]!=null)Arrays.fill(clip[0],0f);
            }
        }
        if(stopped)return;
        log("done="+ONSETS+" baseline="+hits[0]+" passed="+hits[1]+" elapsed_ms="+(now()-boot));
        show("整句命中  ·  "+hits[0]+" → "+hits[1]+" / "+ONSETS);
    }
    private void runHandoffs(long boot,PocketVoice voice,AndroidTrial.LocalAsr decoder,Listen listener)throws Exception{
        int passed=0;
        for(int i=0;i<QUESTIONS.length&&!stopped;i++){
            String[] parts=QUESTIONS[i];
            String line=String.join("",parts);
            show("听完这句话  ·  "+(i+1)+" / "+QUESTIONS.length+"\n\n"+line);
            short[] audio=input(voice.synthesize(line,"倾听",102),voice.sampleRate());
            if(stopped)return;
            Vad vad=listener.detector();
            if(vad==null)throw new IllegalStateException();
            try{
                HandoffReplay test=new HandoffReplay(audio,()->!stopped,SilentReplay::now,SystemClock::sleep);
                if(test.run(window->{
                    vad.acceptWaveform(window);
                    boolean active=vad.isSpeechDetected();
                    while(!vad.empty())vad.pop();
                    return active;
                },decoder,parts[0],parts[2]))passed++;
                if(stopped)return;
                log(test.metrics(i));
                save();
            }finally{vad.release();Arrays.fill(audio,(short)0);}
        }
        if(stopped)return;
        log("done="+QUESTIONS.length+" passed="+passed+" elapsed_ms="+(now()-boot));
        show("回放结束  ·  "+passed+" / "+QUESTIONS.length+"\n\n点一下退出");
        runOnUiThread(()->caption.setOnClickListener(v->finish()));
    }
    private short[] fixture(PocketVoice voice,Expected e,int i,String tone)throws Exception{
        if(e==Expected.QUIET)return new short[RATE*2];
        float[] first=voice.synthesize(e.lines[i],tone,102);
        int rate=voice.sampleRate();
        // Slowing playback by resampling also lowers pitch. This is a stress input.
        if(e==Expected.SLOW)return input(first,rate*2/3);
        if(e!=Expected.GAP)return input(first,rate);
        float[] next=voice.synthesize(QUESTION,tone,102);
        int end=first.length,start=0;
        while(end>0&&Math.abs(first[end-1])<.02f)end--;
        while(start<next.length&&Math.abs(next[start])<.02f)start++;
        if(end==0||start==next.length)throw new IllegalStateException("Silent fixture");
        int offset=end+gapMs(i)*rate/1000;
        float[] joined=new float[offset+next.length-start];
        System.arraycopy(first,0,joined,0,end);
        System.arraycopy(next,start,joined,offset,next.length-start);
        return input(joined,rate);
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
        volatile int completed;
        volatile long firstDecode=-1,decodeTotal;
        int calls,busy,holds,resumes;
        int quietWindows,injected,restarts,finalCalls;
        volatile int finalDone;
        volatile long addedDelay;
        long rejected=-1,retryWait=-1;
        public void pause(){holds++;if(hold<0)hold=now();}
        public void resume(){resumes++;play=now();}
        public void flush(){cut=now();}
    }
    // Test the same waveform under known and uncertain playback conditions.
    // Emulate the system flag, never record or play actual media.
    private static boolean music(Expected e,long elapsed){
        if(elapsed<240)return true; // our own track's tail
        switch(e){
            case STOP:case LONG:case TURN:return true;
            case ASK:return elapsed>=360;
            default:return false;
        }
    }
    private boolean replay(Expected expected,int index,int order,short[] pcm,AndroidTrial.LocalAsr decoder,
                           Listen listener,PcmBridge.Policy policy,boolean control){
        Head head=new Head();
        Vad vad=listener.detector();
        if(vad==null)throw new IllegalStateException();
        long start=now(),first=-1,slip=0;
        short[] frame=new short[FRAME];
        try(PcmBridge bridge=new PcmBridge(true,true,true,window->{
            vad.acceptWaveform(window);
            boolean active=vad.isSpeechDetected();
            while(!vad.empty())vad.pop();
            if(busyTest){
                if(active&&head.quietWindows>=22&&head.busy>0)head.restarts++;
                head.quietWindows=active?0:head.quietWindows+1;
            }
            return active;
        },(samples,result)->{
            head.calls++;
            long submitted=now();
            // Each VAD window is 32 ms. The probe fires at 224 ms and only
            // the full endpoint reaches 704 ms in these short fixtures.
            boolean endpoint=busyTest&&head.quietWindows>=22;
            if(endpoint)head.finalCalls++;
            if(endpoint&&index==1&&head.injected<2){
                head.injected++;head.busy++;
                if(head.rejected<0)head.rejected=submitted;
                return false;
            }
            boolean accepted=decoder.submit(samples,words->{
                if(busyTest&&index==0&&!endpoint){
                    // Keep the sole decoder occupied through the endpoint.
                    // Only delay the real callback. Never stall the PCM clock.
                    long delay=Math.max(0,submitted+(expected==Expected.GAP?880:600)-now());
                    SystemClock.sleep(delay);
                    head.addedDelay+=delay;
                }
                result.accept(words);
                if(endpoint)head.finalDone++;
                head.decoded=now()-submitted;
                if(head.firstDecode<0)head.firstDecode=head.decoded;
                head.decodeTotal+=head.decoded;
                head.completed++;
            });
            if(!accepted){
                head.busy++;
                if(endpoint&&head.rejected<0)head.rejected=submitted;
            }else if(endpoint&&head.rejected>=0&&head.restarts==0)head.retryWait=submitted-head.rejected;
            return accepted;
        },SilentReplay::now,head,policy,media&&!control?()->music(expected,now()-head.hold):null)){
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
                // A rejected endpoint can still be waiting for its retry. Keep polling the silent tail.
                if(!bridge.accepting()&&head.busy==0&&head.completed==head.calls)break;
            }
            if(stopped)return false;
            bridge.poll();
            boolean draft=bridge.localDraft()!=null;
            boolean paused=head.hold>=0,cut=head.cut>=0;
            boolean match=expected.matched(head,draft);
            // TURN is the player's actual request while a movie is playing.
            // Blocking it is a missed turn even when the risk flag is correct.
            if(media&&(expected==Expected.LONG||expected==Expected.STOP||expected==Expected.ASK))
                match=!cut&&!draft&&(!paused||head.play>=0);
            if(media&&(expected==Expected.ACK||expected==Expected.PAUSE)&&bridge.manualOnly())match=false;
            if(early&&(head.resumes>1||cut&&head.resumes>0||head.completed+head.busy!=head.calls))match=false;
            String extra=early?String.format(Locale.ROOT,
                " order=%d holds=%d resumes=%d busy=%d completed=%d first_decode_ms=%d decode_total_ms=%d gap_ms=%d",
                order,head.holds,head.resumes,head.busy,head.completed,head.firstDecode,head.decodeTotal,
                expected==Expected.GAP?gapMs(index):0):"";
            if(media)extra+=" guarded="+!control+" manual="+bridge.manualOnly();
            if(busyTest)extra+=String.format(Locale.ROOT,
                " injected=%d added_delay_ms=%d final_calls=%d final_done=%d retry_wait_ms=%d restarts=%d",
                head.injected,head.addedDelay,head.finalCalls,head.finalDone,head.retryWait,head.restarts);
            log(String.format(Locale.ROOT,
                "policy=%s case=%s-%d ok=%b hold_ms=%d cut_ms=%d resume_ms=%d decode_ms=%d calls=%d draft=%b slip_ms=%d",
                policy,expected,index,match,paused&&first>=0?head.hold-first:-1,cut&&first>=0?head.cut-first:-1,
                head.play<0?-1:head.play-head.hold,head.decoded,head.calls,draft,slip)+extra);
            return match;
        }finally{vad.release();}
    }
}
