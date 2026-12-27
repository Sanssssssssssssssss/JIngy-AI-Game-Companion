package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One ordinary spoken reply, one capture worker, one player. Never reuse after close. */
final class PcmBridge implements AutoCloseable {
    static final int FRAME=320, RATE=16000;
    private static final int ROLL=RATE*960/1000, MAX=12*RATE, END=RATE*704/1000;
    interface Detector {
        /** Called on the capture worker with 512 new samples. Includes onset hysteresis. */
        boolean voice(float[] pcm);
    }
    interface Decoder {
        /** A single nonblocking local submission. A busy decoder rejects immediately. */
        boolean submit(float[] audio,Consumer<String> result);
    }
    enum Action { PLAY, HOLD, CUT }
    // Keep the original 1 s policy as the control. The alternatives share its onset.
    enum Policy {
        ORIGINAL(1,false), DELAYED(2,false), REVIEW(2,true), CONFIRM(3,true);
        final int limit;
        final boolean review;
        Policy(int seconds,boolean review){limit=seconds*RATE;this.review=review;}
    }
    interface Player {
        void pause();
        void resume();
        void flush();
    }

    private final class Input implements DuplexGuard.Sink {
        @Override public void reset(){
            if(open)action=Action.CUT;
            open=false;pending=null;draft=null;
            Arrays.fill(history,(short)0);
        }
        @Override public void pcm(byte[] frame){
            for(int i=0;i<frame.length;i+=2)
                history[count++%history.length]=(short)((frame[i]&255)|(frame[i+1]<<8));
            prepareWindow();
        }
    }
    private final DuplexGuard access=new DuplexGuard(new Input());
    private final long token;
    private final short[] history=new short[ROLL+MAX+FRAME*2];
    private final float[] window=new float[512];
    private final Detector detector;
    private final Decoder decoder;
    private final LongSupplier millis;
    private final Player track;
    private final Policy policy;
    private volatile Action action=Action.PLAY;
    private Action applied=Action.PLAY;
    private volatile boolean open,ended;
    private boolean ready;
    private int count,processed,onset=-1,last,consumed;
    private long deadline;
    private Object pending;
    private String draft;

    PcmBridge(boolean permission,boolean consent,boolean isolated,Detector vad,Decoder decoder,LongSupplier millis,Player track){
        this(permission,consent,isolated,vad,decoder,millis,track,Policy.ORIGINAL);
    }
    PcmBridge(boolean permission,boolean consent,boolean isolated,Detector vad,Decoder decoder,LongSupplier millis,Player track,Policy policy){
        detector=vad;this.decoder=decoder;this.millis=millis;this.track=track;
        this.policy=policy;
        token=access.trial(permission,consent,isolated&&vad!=null);
        open=token!=0;
    }
    boolean accepting(){return open&&!ended;}

    // Android's Recorder can return a partial read. Keep the samples, not the caller's array.
    boolean samples(short[] pcm,int n){
        if(!accepting()||pcm==null||n<=0||n>pcm.length||n>FRAME)return false;
        if(!access.callback(token,()->{
            for(int i=0;i<n;i++)history[count++%history.length]=pcm[i];
            prepareWindow();
        }))return false;
        return detect();
    }
    boolean packet(byte[] pcm16le){
        return accepting()&&access.pcm(token,pcm16le)&&detect();
    }
    private void prepareWindow(){
        ready=count-processed>=window.length;
        if(ready)for(int i=0;i<window.length;i++)window[i]=history[processed++%history.length]/32768f;
    }
    private boolean detect(){
        // JNI must not hold the permission lock. A revocation wins over a late verdict.
        if(!ready)return open;
        boolean speech;
        try{speech=detector.voice(window);}
        finally{Arrays.fill(window,0f);}
        return access.callback(token,()->decision(speech));
    }
    private void decision(boolean speech){
        // The decoder can commit CUT while the capture worker is outside the lock in JNI.
        if(ended)return;
        expire();
        if(speech){
            if(onset<0){
                pending=null;
                onset=processed;action=Action.HOLD;
            }
            last=processed;
            if(last-onset>=policy.limit)action=Action.CUT;
        }
        if(onset<0||processed-last<END&&processed-onset<MAX)return;
        boolean longer=action==Action.CUT;
        boolean review=policy.review&&last-onset>=RATE;
        int start=Math.max(consumed,onset-ROLL);
        onset=-1;
        if(longer)ended=true;
        // Snapshot exactly once at the end of the utterance. No ASR work during silence.
        float[] audio=new float[processed-start];
        for(int i=0;i<audio.length;i++){
            int at=(start+i)%history.length;
            audio[i]=history[at]/32768f;
            history[at]=0;
        }
        consumed=processed;
        if(longer)Arrays.fill(history,(short)0);
        Object ticket=pending=new Object();
        deadline=millis.getAsLong()+400;
        if(!decoder.submit(audio,text->access.callback(token,()->{
            expire();
            if(ticket!=pending)return;
            pending=null;
            if(longer)draft=text;
            else{
                String words=text==null?"":text.replaceAll("[\\p{P}\\s]","");
                boolean stop=words.matches("停|暂停|等等|等一下|别说了");
                if(stop||(review&&!words.isEmpty()&&!keepPlaying(words))){
                    if(!stop)draft=text;
                    action=Action.CUT;ended=true;
                    Arrays.fill(history,(short)0);
                }else action=Action.PLAY;
            }
        }))){
            Arrays.fill(audio,0f);pending=null;
            if(!longer)action=Action.PLAY;
        }
    }
    private boolean keepPlaying(String words){
        if(policy==Policy.CONFIRM){
            // Keep requests like “不是让你继续说” out of the resumption grammar.
            if(words.matches(".*(为什么|谁|不是|怎么|别再|不要再|不能|不许|吗).*"))return false;
            String intro="(嗯{1,3}|哦|好(的)?|行|对|没事|我知道了?|你?(别|不要|不用)停|也?请)?";
            if(words.matches(intro+"你?(继续|接着)(说|讲|播|播放|聊)?(吧|呀|啊)?"))return true;
            if(words.matches(intro+"我还?在听(着|呢)?"))return true;
        }
        return words.matches("(你)?(先)?(别|不要|不用|不)(暂停|停|停下|停下来)(呀|啊|吧)?"
            +"|(你)?(继续|接着)(说|讲|播|播放)?(吧|呀|啊)?|.{0,3}我在听(着|呢)?");
    }
    private void expire(){
        if(pending!=null&&action==Action.HOLD&&millis.getAsLong()>=deadline){
            pending=null;action=Action.PLAY;
        }
    }
    // Only the owning player calls this, before its next nonblocking write.
    Action poll(){
        access.callback(token,()->{
            expire();
            if(action==Action.PLAY&&applied==Action.HOLD){track.resume();applied=Action.PLAY;}
        });
        Action state=action;
        if(state!=Action.PLAY&&state!=applied){
            if(applied!=Action.HOLD)track.pause();
            if(state==Action.CUT)track.flush();
            applied=state;
        }
        return applied;
    }
    String localDraft(){
        String[] value={null};
        access.callback(token,()->{value[0]=draft;draft=null;});
        return value[0];
    }
    @Override public void close(){access.stop();}
}
