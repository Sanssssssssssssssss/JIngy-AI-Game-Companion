package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.function.Consumer;

/** Exercise the real gate, asynchronous decoder, hold and player cursor without Android. */
public final class DisconnectCheck implements PcmBridge.Player {
    private boolean visible=true;
    private int holds,flushes,resumes,head;
    private long now;
    private Consumer<String> answer;
    private final TrialPermit permit=new TrialPermit(42,true,()->visible);
    private final PcmBridge bridge=new PcmBridge(true,true,true,x->x[0]>.1f,(pcm,callback)->{
        answer=callback;return true;
    },()->now,this,PcmBridge.Policy.CONFIRM);
    public void pause(){holds++;}
    public void resume(){resumes++;}
    public void flush(){flushes++;}
    private void poll(){
        if(bridge.poll()==PcmBridge.Action.PLAY)head++;
    }
    private void feed(int frames,short value){
        short[] pcm=new short[320];
        Arrays.fill(pcm,value);
        for(int i=0;i<frames;i++){
            now+=20;
            assert bridge.samples(pcm,pcm.length);
            poll();
        }
    }
    private DisconnectCheck(){
        feed(55,(short)0);feed(16,(short)5000);
        int before=head;
        feed(40,(short)0);
        assert holds==1&&answer!=null&&head==before;
    }
    private void unplug(boolean decoderFirst){
        if(decoderFirst)answer.accept("嗯");
        assert !permit.removed(68)&&permit.allowed();
        assert permit.removed(42);
        if(!decoderFirst)answer.accept("嗯");
        assert !permit.playback(true,true,0,this::poll);
        bridge.close();poll();
        assert flushes==1&&resumes==0;
        assert !permit.playback(true,false,42,this::poll)&&resumes==0;
    }
    public static void main(String[] args){
        if(!DisconnectCheck.class.desiredAssertionStatus())throw new AssertionError();
        new DisconnectCheck().unplug(false);
        new DisconnectCheck().unplug(true);
        DisconnectCheck ok=new DisconnectCheck();
        int head=ok.head;
        ok.answer.accept("嗯");
        assert ok.permit.playback(true,true,0,ok::poll);
        assert ok.resumes==1&&ok.head==head+1&&ok.flushes==0;
        for(int cause=0;cause<4;cause++){
            DisconnectCheck s=new DisconnectCheck();
            s.answer.accept("嗯");
            if(cause==0)s.permit.cancel();
            if(cause==1)s.visible=false;
            assert !s.permit.playback(cause!=2,cause!=3,0,s::poll);
            s.visible=true;
            assert !s.permit.playback(true,false,42,s::poll)&&s.resumes==0;
        }
        TrialPermit denied=new TrialPermit(42,false,()->true);
        assert !denied.use(true,()->{throw new AssertionError();});
        System.out.println("PASS original cursor resumes once, removal before/after verdict, reconnect, focus loss, stop, missing route and permission");
    }
}
