package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** One synthetic question through the same post-CUT loop as LabSession. No audio devices. */
final class HandoffReplay implements TrialPermit.Output {
    private final short[] source,frame=new short[PcmBridge.FRAME];
    private final BooleanSupplier active;
    private final LongSupplier clock;
    private final LongConsumer sleep;
    private int at,starts,holds,writes,calls,first,last;
    private long start,cut=-1,submitted=-1,finished,slip;
    private boolean playing,early,whole,draft,prefix,suffix,host;

    HandoffReplay(short[] source,BooleanSupplier active,LongSupplier clock,LongConsumer sleep){
        this.source=source;this.active=active;this.clock=clock;this.sleep=sleep;
        last=source.length;
        while(first<last&&Math.abs((int)source[first])<656)first++;
        while(last>first&&Math.abs((int)source[last-1])<656)last--;
        if(first==last)throw new IllegalArgumentException("silent fixture");
    }
    // Keep an unfinished dummy reply queued. No AudioTrack and no speaker.
    public int startSilence(){starts++;playing=true;return 1;}
    public int head(){return playing?1:0;}
    public int routed(){return playing?42:0;}
    public int write(float[] data,int offset,int n){writes++;return n;}
    public void pause(){holds++;playing=false;}
    public void flush(){}

    private void tick(PcmBridge bridge){
        if(!bridge.accepting()||at>=source.length){sleep.accept(10);return;}
        long target=start+1000L*at/PcmBridge.RATE;
        sleep.accept(Math.max(0,target-clock.getAsLong()));
        if(!active.getAsBoolean())return;
        slip=Math.max(slip,clock.getAsLong()-target);
        int count=Math.min(frame.length,source.length-at);
        System.arraycopy(source,at,frame,0,count);
        at+=count;
        bridge.samples(frame,count);
    }
    // PcmBridge submits at a complete 512-sample VAD boundary. Verify the
    // actual samples sent to ASR, independently of any mistakes in its text.
    private boolean wholeClip(float[] pcm){
        int end=at-at%512,begin=end-pcm.length;
        if(begin<0||begin>first||end<last)return false;
        for(int i=begin;i<end;i++)if(pcm[i-begin]!=source[i]/32768f)return false;
        return true;
    }
    boolean run(PcmBridge.Detector vad,PcmBridge.Decoder decoder,String head,String tail){
        TrialPermit permit=new TrialPermit(42,true,active);
        TrialPermit.Playback playback=permit.new Playback(this,clock);
        try(PcmBridge bridge=new PcmBridge(true,true,true,vad,(pcm,result)->{
            calls++;
            submitted=clock.getAsLong();
            whole=wholeClip(pcm);
            return decoder.submit(pcm,result);
        },clock,playback,PcmBridge.Policy.CONFIRM)){
            start=clock.getAsLong();
            long deadline=start+25000;
            float[] dummy=new float[1];
            if(!playback.start(true)||!playback.ready())return false;
            while(permit.allowed()&&clock.getAsLong()<deadline){
                tick(bridge);
                if(!playback.step(true,bridge::poll,dummy))return false;
                if(playback.action()==PcmBridge.Action.CUT){
                    cut=clock.getAsLong();
                    early=bridge.accepting()&&at<last;
                    String text=playback.finishCut(deadline,active,bridge::takeCut,()->tick(bridge));
                    finished=clock.getAsLong();
                    if(text==null)return false;
                    String words=text.replaceAll("[\\p{P}\\s]","");
                    draft=!words.isEmpty();
                    prefix=words.startsWith(head);
                    suffix=words.endsWith(tail);
                    host=early&&holds==1&&starts==1&&writes==1&&calls==1&&submitted>cut
                        &&!bridge.accepting()&&draft&&bridge.localDraft()==null;
                    return passed();
                }
                if(at>=source.length&&playback.action()==PcmBridge.Action.PLAY)return false;
            }
            return false;
        }finally{permit.cancel();Arrays.fill(frame,(short)0);}
    }
    private boolean passed(){return host&&whole&&prefix&&suffix;}
    String metrics(int index){
        return String.format(Locale.ROOT,
            "case=%d ok=%b host=%b early_cut=%b whole_pcm=%b draft=%b prefix=%b suffix=%b calls=%d"+
            " cut_ms=%d cut_to_submit_ms=%d submit_to_draft_ms=%d slip_ms=%d",
            index,passed(),host,early,whole,draft,prefix,suffix,calls,cut<0?-1:cut-start,
            submitted<0||cut<0?-1:submitted-cut,!draft?-1:finished-submitted,slip);
    }
}
