package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One ordinary spoken reply, one capture worker, one player. Never reuse after close. */
final class PcmBridge implements AutoCloseable {
    static final int FRAME=320, RATE=16000;
    private static final int ROLL=RATE*960/1000, MAX=12*RATE, END=RATE*704/1000;
    // OpenSkydive e5a5ddf speech_detect._Blocks and voice_overlap.ACK_UNDER_S.
    // Round 500 ms up to a Silero window. Short interjections get a longer continuation gap.
    private static final int LIVE_END=RATE*512/1000, ACK_END=RATE*640/1000, ACK_UNDER=RATE*600/1000;
    // A final local decode can take longer once the old reply is already gone.
    private static final int CUT_DECODE_MS=2000;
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
        ORIGINAL(1,false), DELAYED(2,false), REVIEW(2,true), CONFIRM(3,true), CONVERSE(3,true), EARLY_ACK(3,true);
        final int limit;
        final boolean review;
        Policy(int seconds,boolean review){limit=seconds*RATE;this.review=review;}
        boolean conversational(){return this==CONVERSE||this==EARLY_ACK;}
    }
    interface Player {
        void pause();
        void resume();
        void flush();
        default boolean duck(int divisor){return false;}
    }

    // isMusicActive includes our own track. On RP Duo it can remain true
    // for ~240 ms after pause() returns. Only query while actually paused.
    private static final class Pause {
        final long start;
        long next;
        boolean sampled,active;
        volatile boolean clear;
        Pause(long now){start=now;next=now+260;}
        // Only the capture worker calls this. No binder calls under the
        // permission lock or on the thread driving playback.
        boolean interference(long now,BooleanSupplier music){
            boolean playing;
            try{playing=music.getAsBoolean();}
            catch(RuntimeException unavailable){return true;}
            next=now+20;
            if(sampled&&playing==active){
                if(playing)return true;
                clear=true;
                next=now+100;
                return false;
            }
            if(!clear&&now<start+320){
                sampled=true;active=playing;
                return false;
            }
            // A later arrival after the initial quiet check, or an
            // unstable signal at the end of the sampling window.
            return true;
        }
    }
    private final BooleanSupplier music;
    private volatile Pause paused;
    private volatile boolean diverted;
    boolean manualOnly(){return diverted;}
    private boolean checking;
    private Runnable waitingResult;
    private void checkPlayback(){
        Pause epoch=paused;
        if(epoch==null)return;
        long now=millis.getAsLong();
        if(now<epoch.next)return;
        synchronized(access){
            if(!accepting()||epoch!=paused||action==Action.PLAY)return;
            checking=true;
        }
        // The decoder can finish during the system query. Its verdict
        // must not flush the track before the media check has returned.
        boolean interference=epoch.interference(now,music);
        synchronized(access){
            checking=false;
            if(!open||epoch!=paused){waitingResult=null;return;}
            if(interference)divert();
            else if(!ready)releaseResult();
        }
    }
    private void releaseResult(){
        Runnable result=waitingResult;
        waitingResult=null;
        if(result!=null)result.run();
    }
    // Resume the interrupted reply, close capture and drop this turn. Do
    // not use close(): that is a revocation which must stop playback too.
    void inputEnded(){
        synchronized(access){
            if(accepting())divert();
        }
    }
    private void divert(){
        diverted=ended=true;
        discardFinal();draft=null;probe=null;
        Arrays.fill(history,(short)0);
        // Once the old reply has been flushed there is nothing to resume.
        if(action!=Action.CUT)action=Action.PLAY;
    }

    private final class Input implements DuplexGuard.Sink {
        @Override public void reset(){
            if(open)action=Action.CUT;
            open=false;discardFinal();draft=null;probe=null;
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
    private int count,processed,onset=-1,last,consumed,heldEnd;
    private long deadline;
    private Object pending;
    private float[] deferred;
    private Consumer<String> deferredResult;
    private long retryAt;
    private String draft;
    private Object probe;
    private boolean acknowledged,probed,overlap;
    private volatile boolean stopCommand,wholeTurn;
    boolean stopCommand(){return stopCommand;}
    boolean wholeTurn(){return wholeTurn;}

    PcmBridge(boolean permission,boolean consent,boolean isolated,Detector vad,Decoder decoder,LongSupplier millis,Player track){
        this(permission,consent,isolated,vad,decoder,millis,track,Policy.ORIGINAL);
    }
    PcmBridge(boolean permission,boolean consent,boolean isolated,Detector vad,Decoder decoder,LongSupplier millis,Player track,Policy policy){
        this(permission,consent,isolated,vad,decoder,millis,track,policy,null);
    }
    PcmBridge(boolean permission,boolean consent,boolean isolated,Detector vad,Decoder decoder,LongSupplier millis,Player track,
              Policy policy,BooleanSupplier music){
        this.music=music;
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
        // A complete window stays marked ready across the route query and VAD.
        // Both run outside the lock so revocation can interrupt either one.
        boolean speech;
        try{
            checkPlayback();
            if(!accepting())return false;
            if(!ready)return open;
            speech=detector.voice(window);
        }finally{if(ready)Arrays.fill(window,0f);}
        return access.callback(token,()->{
            ready=false;
            decision(speech);
            releaseResult();
        });
    }
    private void decision(boolean speech){
        // The decoder can commit CUT while the capture worker is outside the lock in JNI.
        if(ended)return;
        serviceFinal(!speech);
        if(heldEnd!=0){
            if(!speech)return;
            // The speaker continued before the local verdict. Cancel only the
            // provisional endpoint. Keep the original onset and its 12 s limit.
            heldEnd=0;
            discardFinal();
        }
        if(speech){
            if(onset<0){
                discardFinal();probed=false;
                onset=processed;action=Action.HOLD;
            }
            acknowledged=false;
            last=processed;
            if(last-onset>=policy.limit)action=Action.CUT;
        }
        if(onset<0)return;
        if(music!=null&&processed-onset>=RATE/2&&(paused==null||!paused.clear)){
            divert();return;
        }
        int end=END;
        if(overlap&&probe==null&&action==Action.HOLD)
            end=acknowledged||last-onset<ACK_UNDER?ACK_END:LIVE_END;
        if(processed-last<end&&processed-onset<MAX){
            if(policy==Policy.EARLY_ACK&&!speech&&last-onset<RATE
                    &&(music==null||paused!=null&&paused.clear))earlyAck();
            return;
        }
        boolean longer=action==Action.CUT;
        boolean complete=processed-last>=end; // The 12 s safety cutoff can leave a fragment.
        boolean review=policy.review&&last-onset>=RATE;
        int start=Math.max(consumed,onset-ROLL);
        if(longer)ended=true;
        if(acknowledged){
            consume(processed);
            action=Action.PLAY;
            return;
        }
        // Only the complete endpoint may authorize CUT or a draft.
        // Keep the ASR window and absolute deadline. Replace the remaining silence with padding.
        int padding=complete?END-(processed-last):0;
        float[] audio=new float[processed-start+padding];
        for(int i=start;i<processed;i++)audio[i-start]=history[i%history.length]/32768f;
        if(policy==Policy.EARLY_ACK&&!longer)heldEnd=processed;
        else consume(processed);
        if(longer)Arrays.fill(history,(short)0);
        Object ticket=pending=new Object();
        int waitMs=policy.conversational()?650:400;
        // Once the old voice has been flushed there is no benefit to giving
        // a long local decode the short interruption verdict deadline.
        if(longer&&(policy==Policy.CONFIRM||policy==Policy.EARLY_ACK))waitMs=CUT_DECODE_MS;
        deadline=millis.getAsLong()+waitMs+padding*1000/RATE;
        submitFinal(audio,text->access.callback(token,()->finish(ticket,text,longer,review,complete)));
    }
    private void consume(int through){
        for(int i=Math.max(consumed,onset-ROLL);i<through;i++)history[i%history.length]=0;
        consumed=through;
        onset=-1;
        heldEnd=0;
    }
    private void finish(Object ticket,String text,boolean longer,boolean review,boolean complete){
        serviceFinal(false);
        if(ticket!=pending||deferred!=null)return;
        // A syllable already in the detector may cancel this provisional end.
        if(checking||(ready&&heldEnd!=0)){
            waitingResult=()->finish(ticket,text,longer,review,complete);
            return;
        }
        if(heldEnd!=0)consume(heldEnd);
        pending=null;
        String words=text==null?"":text.replaceAll("[\\p{P}\\s]","");
        Intent intent=classify(words,review);
        wholeTurn=complete&&intent==Intent.TURN;
        if(longer){
            if(intent==Intent.STOP)stopCommand=true;
            else draft=text;
        }else{
            if(intent!=Intent.RESUME){
                if(intent==Intent.TURN)draft=text;
                else stopCommand=true;
                action=Action.CUT;ended=true;
                Arrays.fill(history,(short)0);
            }else action=Action.PLAY;
        }
    }
    private void submitFinal(float[] audio,Consumer<String> result){
        if(decoder.submit(audio,result))return;
        if(policy==Policy.EARLY_ACK){
            // Busy is a rejection. The bridge still owns this one endpoint.
            deferred=audio;deferredResult=result;
            retryAt=millis.getAsLong()+40;
        }else{
            Arrays.fill(audio,0f);pending=null;
            if(action==Action.HOLD)action=Action.PLAY;
        }
    }
    // One speculative read per short utterance. It can only resume, never cut
    // or consume the ring. A second syllable invalidates even a completed read.
    private void earlyAck(){
        int quiet=processed-last;
        if(!probed&&probe==null&&quiet>=RATE*224/1000){
            probed=true;
            int start=Math.max(consumed,onset-ROLL);
            float[] audio=new float[last+END-start]; // Pad the unobserved tail with silence.
            for(int i=start;i<processed;i++)audio[i-start]=history[i%history.length]/32768f;
            Object ticket=probe=new Object();
            int voiceEnd=last;
            if(!decoder.submit(audio,text->access.callback(token,()->{
                if(ticket!=probe)return;
                probe=null;
                serviceFinal(false);
                if(onset<0||heldEnd!=0||last!=voiceEnd)return;
                acknowledged=text!=null&&ack(text.replaceAll("[\\p{P}\\s]",""));
            }))){
                probe=null;Arrays.fill(audio,0f);
            }
        }
    }
    private static boolean ack(String words){
        return words.matches("嗯{1,4}|哦{1,3}|好(?:的|呀|啊)?|对(?:的|呀|啊)?|行啊?|是的|知道啦");
    }
    private enum Intent { RESUME, STOP, TURN }
    private Intent classify(String words,boolean review){
        if(words.isEmpty())return Intent.RESUME;
        if(!policy.conversational()){
            if(words.matches("停|暂停|等等|等一下|别说了"))return Intent.STOP;
            return review&&!keepPlaying(words)?Intent.TURN:Intent.RESUME;
        }
        // A command must stand on its own. Quoting a stop, asking a question
        // and changing the subject must never discard a potential new turn.
        if(words.matches("(?:小鲸)?(?:请|你|先){0,3}(?:暂?停(?:下|一下|一会儿?)?|等等|等一下|别(?:再)?(?:说|讲|播)[了啦]?)(?:呀|吧|啊)?"))
            return Intent.STOP;
        if(ack(words)||keepPlaying(words))
            return Intent.RESUME;
        boolean request=words.matches("(换|跳|重来|回去|慢|等等|不对|我想|我不|不是|等会|能不能|我有.{0,2}问题|我问).{0,12}")
            ||words.matches("(?:你?先)?别.{1,5}了|先.{1,4}一下");
        boolean ask=words.matches("(?:这|那|[他她它你我]|刚才|又|是|在|叫){0,4}(谁|怎么|什么|哪[里儿位个]|为什么|为啥|多久).*")
            ||words.matches(".{1,6}(?:是|叫|在|有)(?:谁|什么|哪[里儿位个])(?:呀|呢|啊|来着)?");
        return review||request||ask?Intent.TURN:Intent.RESUME;
    }
    private boolean keepPlaying(String words){
        if(policy==Policy.CONFIRM||policy.conversational()){
            // Keep requests like “不是让你继续说” out of the resumption grammar.
            if(words.matches(".*(为什么|谁|不是|怎么|别再|不要再|不能|不许|吗).*"))return false;
            if(policy.conversational()){
                if(words.matches(".*(?:别|不要|不用)(?:说|讲|播).*"))return false;
                // A homophone alone never means stop. Only resume if the
                // surrounding clause explicitly confirms continued listening.
                if(words.matches("我没(?:有)?(?:说|叫|让|要)(?:让|叫|要)?你(?:暂?停|听)(?:下|下来|啊|呀)?"))return true;
                if(words.matches("(?:你?(?:别|不用|不要)(?!再|讲|说|播).{0,2}|嗯+|好[的啊]?|行啊?)?我还?在听[着呢啊]*"))return true;
                if(words.matches("(?:请|嗯+|好[的啊]?|行啊?)?你?(?:接着|继续)?(?:说|讲|播)下去[吧啊呀]?"))return true;
                // An explicit, complete request after a brief interjection.
                if(!words.matches(".*(?:不|没|别|谁|如果|让|问|以为|为何|叫|说|凭什么|要是).*")&&
                   words.matches(".{1,2}你(?:继续|接着)(?:说|讲|播|聊)?[吧呀啊]?"))return true;
            }
            String intro="(嗯{1,3}|哦|好(的)?|行|对|没事|我知道了?|你?(别|不要|不用)停|也?请)?";
            if(words.matches(intro+"你?(继续|接着)(说|讲|播|播放|聊)?(吧|呀|啊)?"))return true;
            if(words.matches(intro+"我还?在听(着|呢)?"))return true;
        }
        return words.matches("(你)?(先)?(别|不要|不用|不)(暂停|停|停下|停下来)(呀|啊|吧)?"
            +"|(你)?(继续|接着)(说|讲|播|播放)?(吧|呀|啊)?|.{0,3}我在听(着|呢)?");
    }
    private void discardFinal(){
        pending=null;waitingResult=null;
        if(deferred!=null){
            Arrays.fill(deferred,0f);
            deferred=null;deferredResult=null;
        }
    }
    private void serviceFinal(boolean canRetry){
        if(pending==null)return;
        long now=millis.getAsLong();
        if(now>=deadline&&(action==Action.HOLD||policy==Policy.EARLY_ACK||policy==Policy.CONFIRM)){
            if(heldEnd!=0)consume(heldEnd);
            discardFinal();
            if(action==Action.HOLD)action=Action.PLAY;
            return;
        }
        // LocalAsr's only worker is still busy inside its own callback. Retry
        // on an existing player/capture tick, preserving the original deadline.
        if(canRetry&&deferred!=null&&probe==null&&now>=retryAt){
            float[] audio=deferred;
            Consumer<String> result=deferredResult;
            deferred=null;deferredResult=null;
            submitFinal(audio,result);
        }
    }
    // Only the owning player calls this, before its next nonblocking write.
    Action poll(){
        access.callback(token,()->{
            serviceFinal(true);
            if(action==Action.PLAY&&applied==Action.HOLD){paused=null;track.resume();applied=Action.PLAY;}
        });
        Action state;
        synchronized(access){
            state=action;
            // OpenSkydive e5a5ddf, voice_overlap.py: ACK_UNDER_S and
            // Overlap.playback. Keep the clock moving at -36 dB until
            // words arrive, then -18 dB for a provisional acknowledgement.
            // Only a wired stream that keeps verifying its active route
            // can do this. Other players use the existing physical pause.
            if(state==Action.HOLD&&applied==Action.PLAY&&policy==Policy.EARLY_ACK&&music==null
                    &&onset>=0&&last-onset<ACK_UNDER&&track.duck(acknowledged?8:64)){
                overlap=true;
                return Action.PLAY;
            }
            track.duck(1);
        }
        if(state!=Action.PLAY&&state!=applied){
            if(applied!=Action.HOLD)track.pause();
            if(state==Action.CUT)track.flush();
            else if(music!=null)paused=new Pause(millis.getAsLong());
            applied=state;
        }
        return applied;
    }
    String localDraft(){
        String[] value={null};
        access.callback(token,()->{value[0]=draft;draft=null;});
        return value[0];
    }
    // CUT stops playback first. Null means still recording or decoding. An
    // empty string finishes the turn without a draft (e.g. a stop command).
    String takeCut(){
        synchronized(access){
            if(!open)return "";
            if(action!=Action.CUT)throw new IllegalStateException("playback still active");
            if(!ended)return null;
            serviceFinal(true);
            if(pending!=null)return null;
            String text=draft;
            draft=null;
            return text==null?"":text.trim();
        }
    }
    @Override public void close(){access.stop();}
}
