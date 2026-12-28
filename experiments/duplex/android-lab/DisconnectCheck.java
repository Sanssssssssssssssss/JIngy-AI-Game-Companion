package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.function.Consumer;

/** Exercise the real gate, asynchronous decoder, hold and player cursor without Android. */
public final class DisconnectCheck implements TrialPermit.Output {
    private boolean visible=true;
    private int holds,starts,head,route=42,queued,writes,offset;
    private final float[] speech=new float[4096];
    private long now;
    private Consumer<String> answer;
    private final TrialPermit permit=new TrialPermit(42,true,()->visible);
    private final TrialPermit.Playback playback=permit.new Playback(this,()->now);
    private final PcmBridge bridge=new PcmBridge(true,true,true,x->x[0]>.1f,(pcm,callback)->{
        answer=callback;return true;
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
    private DisconnectCheck(){
        assert playback.start(true)&&!playback.ready();
        head=100;
        assert playback.ready();
        feed(55,(short)0);
        assert offset==0&&queued==441;
        interrupt();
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
