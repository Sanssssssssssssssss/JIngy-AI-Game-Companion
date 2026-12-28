package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.function.Consumer;

/** Exercise the real gate, asynchronous decoder, hold and player cursor without Android. */
public final class DisconnectCheck implements TrialPermit.Output {
    private boolean visible=true;
    private int holds,starts,head,route=42,queued,writes,offset;
    private final float[] speech=new float[4096];
    private long now,submitted;
    private int submissions;
    private float[] captured;
    private Consumer<String> answer;
    private final TrialPermit permit=new TrialPermit(42,true,()->visible);
    private final TrialPermit.Playback playback=permit.new Playback(this,()->now);
    private final PcmBridge bridge=new PcmBridge(true,true,true,x->x[0]>.1f,(pcm,callback)->{
        answer=callback;captured=pcm;submitted=now;submissions++;return true;
    },()->now,playback,PcmBridge.Policy.CONFIRM);
    public int routed(){return route;}
    public int head(){return head;}
    public void pause(){holds++;route=0;}
    public void flush(){head=queued=0;}
    public int startSilence(){
        assert queued==0:"speech retained on restart";
        starts++;
        return 100;
    }
    public int write(float[] samples,int start,int count){
        assert route==42&&head>0:"speech before silent probe verified";
        if(queued!=0)return 0;
        offset=start;
        writes++;
        return queued=count;
    }
    private boolean step(){return playback.step(true,bridge::poll,speech);}
    private void feed(int frames,short value){
        short[] pcm=new short[320];
        Arrays.fill(pcm,value);
        for(int i=0;i<frames;i++){
            now+=20;
            assert bridge.samples(pcm,pcm.length);
            assert step();
        }
    }
    private DisconnectCheck(){this(true);}
    private DisconnectCheck(boolean shortSound){
        assert playback.start(true)&&!playback.ready();
        head=100;
        assert playback.ready();
        feed(55,(short)0);
        assert offset==0&&queued==441;
        if(shortSound)interrupt();
    }
    private void interrupt(){
        head+=137; // The rest is still in the device queue, not heard yet.
        queued-=137;
        answer=null;
        feed(16,(short)5000);
        feed(40,(short)0);
        assert holds==starts&&answer!=null&&queued==0&&head==0;
        assert playback.action()==PcmBridge.Action.HOLD;
    }
    private void unplug(boolean decoderFirst){
        if(decoderFirst)answer.accept("嗯");
        assert !permit.removed(68)&&permit.allowed();
        assert permit.removed(42);
        if(!decoderFirst)answer.accept("嗯");
        assert !step();
        bridge.close();
        route=42;
        assert !step()&&starts==1;
    }
    private void resume(){
        answer.accept("嗯");
        int before=writes;
        assert step()&&starts==before+1&&writes==before;
        route=42;
        assert step()&&writes==before; // Reported route, no advancing head yet.
        head=100;
        assert step()&&writes==before+1&&offset==before*137;
    }
    private enum End { QUESTION, TIMEOUT, UNPLUG, CANCEL, HIDE, LIMIT }
    private void handoff(int length,End end){
        long start=now;
        String question="我想问刚才那扇门，是谁从里面锁上的？";
        short[] frame=new short[PcmBridge.FRAME];
        // Distinct first and last 80 ms. Only the capture worker receives the
        // tail of long questions. The player must not close it on the first CUT.
        Runnable tick=()->{
            long elapsed=now-start;
            now+=20;
            if(bridge.accepting()){
                int pcm=elapsed<80?6000:elapsed>=length?0:elapsed>=length-80?12000:5000;
                Arrays.fill(frame,(short)pcm);
                assert bridge.samples(frame,frame.length);
            }
            if(answer!=null&&end!=End.TIMEOUT&&now-submitted==(length<3000?160:800))
                answer.accept(question);
        };
        while(playback.action()!=PcmBridge.Action.CUT){
            tick.run();
            assert step()&&now-start<4500;
        }
        assert holds==1&&starts==1&&queued==0;
        assert (length<3000)==(answer!=null);
        long cut=now;
        long until=end==End.LIMIT?cut+140:start+25000;
        String text=playback.finishCut(until,()->end!=End.UNPLUG||now-cut<100,bridge::takeCut,()->{
            tick.run();
            if(end==End.CANCEL)permit.cancel();
            if(end==End.HIDE&&answer!=null&&now-submitted>=800)visible=false;
        });
        if(end==End.QUESTION||end==End.TIMEOUT){
            assert submissions==1&&!bridge.accepting();
            int first=0,last=0;
            for(float value:captured){
                if(value==6000/32768f)first++;
                if(value==12000/32768f)last++;
            }
            assert first==1280&&last==1280:"missing first or last 80 ms";
            if(end==End.QUESTION)assert question.equals(text);
            else assert "".equals(text)&&now-submitted==2000;
            answer.accept("过期结果");
            assert bridge.localDraft()==null;
        }else{
            assert text==null&&!permit.allowed();
            if(end==End.HIDE)assert answer!=null;
            else assert answer==null;
            if(end==End.LIMIT)assert now==until;
        }
        bridge.close();
        if(answer!=null)answer.accept("迟到的草稿");
        assert bridge.localDraft()==null&&starts==1&&writes==1;
        assert !playback.finished(speech.length);
    }
    private static void scoreHandoff(){
        short[] synthetic=new short[6*PcmBridge.RATE];
        Arrays.fill(synthetic,8000,72000,(short)6000);
        for(String response:new String[]{"不要告诉我，出口在哪里？","告诉我，出口在哪里？","不要告诉我出口"}){
            long[] clock={0};
            HandoffReplay test=new HandoffReplay(synthetic,()->true,()->clock[0],ms->clock[0]+=ms);
            boolean ok=test.run(w->w[0]>.1f,(pcm,done)->{done.accept(response);return true;},"不要","哪里");
            assert ok==(response.startsWith("不要")&&response.endsWith("哪里？"));
            assert test.metrics(0).contains("host=true early_cut=true whole_pcm=true");
        }
    }
    public static void main(String[] args){
        if(!DisconnectCheck.class.desiredAssertionStatus())throw new AssertionError();
        new DisconnectCheck().unplug(false);
        new DisconnectCheck().unplug(true);
        DisconnectCheck ok=new DisconnectCheck();
        ok.resume();
        ok.interrupt();
        ok.resume();
        ok.route=17;
        assert !ok.playback.step(true,()->{throw new AssertionError("polled after route loss");},ok.speech);
        DisconnectCheck pending=new DisconnectCheck();
        pending.answer.accept("嗯");
        assert pending.step()&&pending.playback.probing();
        assert pending.permit.removed(42);
        pending.route=42;pending.head=100;
        assert !pending.step()&&pending.writes==1;
        DisconnectCheck stop=new DisconnectCheck();
        stop.answer.accept("暂停");
        assert stop.step()&&stop.playback.action()==PcmBridge.Action.CUT&&stop.starts==1;
        assert "".equals(stop.playback.finishCut(stop.now+500,()->true,stop.bridge::takeCut,
            ()->{throw new AssertionError("stop waited for a new turn");}));
        for(int ms:new int[]{2800,3200,6000,11800})new DisconnectCheck(false).handoff(ms,End.QUESTION);
        for(End end:End.values())if(end!=End.QUESTION)new DisconnectCheck(false).handoff(4000,end);
        scoreHandoff();
        System.out.println("PASS 2.8/3.2/6/11.8 s turns, first & last 80 ms, delayed ASR, expiry, revocation and one draft");
        for(int cause=0;cause<5;cause++){
            DisconnectCheck s=new DisconnectCheck();
            s.answer.accept("嗯");
            if(cause==0)s.permit.cancel();
            if(cause==1)s.visible=false;
            if(cause==3)s.route=17; // Original headset is connected, but no longer the output.
            if(cause==4){assert s.step();s.now+=801;} // No route reported for the probe.
            assert !s.playback.step(cause!=2,s.bridge::poll,s.speech);
            s.visible=true;s.route=42;
            assert !s.step()&&s.writes==1&&s.starts==(cause<3?1:2);
        }
        TrialPermit denied=new TrialPermit(42,false,()->true);
        assert !denied.use(true,()->{throw new AssertionError();});
        System.out.println("PASS silent recheck, changed output without unplug, two resumes from audible position, removal, timeout, focus, stop and permission");
    }
}
