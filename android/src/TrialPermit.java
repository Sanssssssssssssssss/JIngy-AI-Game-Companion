package cn.xiaojing.duo;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** One click, one physical sink, one lifetime. A reconnect never renews it. */
final class TrialPermit {
    final int sink;
    private final BooleanSupplier eligible;
    private volatile boolean live=true;

    TrialPermit(int sink,boolean granted,BooleanSupplier eligible){
        this.sink=sink;
        this.eligible=eligible;
        live=granted&&sink>0&&eligible.getAsBoolean();
    }
    boolean allowed(){return live&&eligible.getAsBoolean();}
    synchronized void cancel(){live=false;}
    synchronized boolean removed(int id){
        if(sink!=id)return false;
        live=false;
        return true;
    }
    // All starts, writes and resume decisions serialize with cancel(). Avoid
    // blocking reads, decoding, or acquiring the capture owner's lock here.
    synchronized boolean use(boolean connected,Runnable step){
        if(!connected||!allowed()){live=false;return false;}
        step.run();
        return true;
    }
    interface Output {
        int startSilence();
        int routed();
        int head();
        int write(float[] samples,int offset,int count);
        void pause();
        void flush();
    }

    // One writer. All AudioTrack operations below run under this permit, including
    // Player callbacks made from poll(). The track head resets to zero on flush.
    final class Playback implements PcmBridge.Player {
        private final Output output;
        private final LongSupplier now;
        private int base,written,silence;
        private long deadline;
        private boolean probing;
        private PcmBridge.Action action=PcmBridge.Action.HOLD;
        private final float[] quiet;
        private int divisor=1;
        Playback(Output output,LongSupplier now){this(output,now,0);}
        Playback(Output output,LongSupplier now,int duckFrames){
            this.output=output;this.now=now;
            quiet=duckFrames>0?new float[duckFrames]:null;
        }
        @Override public boolean duck(int divisor){
            if(quiet==null)return false;
            this.divisor=divisor;
            return true;
        }
        boolean ducked(){return divisor!=1;}
        int queued(){return written;}
        int heard(){
            return Math.min(written,base+Math.max(0,output.head()-silence));
        }
        @Override public void pause(){
            output.pause();
            base=written=heard();
            // No voice frames may remain queued when play() next selects a route.
            output.flush();
            probing=false;
        }
        @Override public void flush(){output.flush();}
        @Override public void resume(){
            silence=output.startSilence();
            if(silence<=0)throw new IllegalStateException();
            deadline=now.getAsLong()+800;
            probing=true;
        }
        boolean start(boolean connected){
            return start(connected,0);
        }
        boolean start(boolean connected,int first){
            return use(connected,()->{base=written=first;resume();action=PcmBridge.Action.PLAY;});
        }
        private boolean verified(){
            int id=output.routed();
            if(probing){
                if(now.getAsLong()>=deadline){cancel();return false;}
                if(id==0||(id==sink&&output.head()<=0))return false;
                probing=false;
            }
            if(id!=sink){cancel();return false;}
            return true;
        }
        boolean ready(){
            synchronized(TrialPermit.this){return allowed()&&verified();}
        }
        boolean step(boolean connected,Supplier<PcmBridge.Action> poll,float[] samples){
            return step(connected,poll,samples,samples.length,441);
        }
        // Only the contiguous prefix published by the synthesizer is readable.
        boolean step(boolean connected,Supplier<PcmBridge.Action> poll,float[] samples,int available,int block){
            synchronized(TrialPermit.this){
                if(!connected||!allowed()){cancel();return false;}
                // Don't let an onset on this tick hide a route change by pausing first.
                if(action==PcmBridge.Action.PLAY&&!probing&&output.routed()!=sink){
                    cancel();return false;
                }
                action=poll.get();
                if(action==PcmBridge.Action.PLAY&&verified()&&written<available){
                    int count=Math.min(block,available-written),n;
                    if(ducked()){
                        // One level per 20 ms PCM chunk. The queue is capped
                        // at four chunks, inside OpenSkydive's duck horizon.
                        // Keep the published voice unchanged for lip sync.
                        count=Math.min(quiet.length,count);
                        for(int i=0;i<count;i++)quiet[i]=samples[written+i]/divisor;
                        n=output.write(quiet,0,count);
                    }else n=output.write(samples,written,count);
                    if(n<0)throw new IllegalStateException();
                    written+=n;
                }
                return allowed();
            }
        }
        PcmBridge.Action action(){return action;}
        // A paused track has no route. Keep checking the original sink and
        // permission while the capture worker and final decoder finish.
        String finishCut(long until,BooleanSupplier connected,Supplier<String> take,Runnable tick){
            if(action!=PcmBridge.Action.CUT)throw new IllegalStateException("playback still active");
            while(allowed()&&connected.getAsBoolean()){
                synchronized(TrialPermit.this){
                    if(!allowed()||now.getAsLong()>=until)break;
                    String result=take.get();
                    if(result!=null)return result;
                }
                tick.run();
            }
            cancel();
            return null;
        }
        boolean audible(){return output.head()>silence;}
        boolean probing(){return probing;}
        boolean finished(int frames){return action==PcmBridge.Action.PLAY&&!probing&&heard()>=frames;}
    }
}
