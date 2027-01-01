package cn.xiaojing.duo;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import com.k2fsa.sherpa.onnx.Vad;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

final class Hardware extends Context {
    static final int RATE=16000,FIRST=137;
    final AudioDeviceInfo wired=new AudioDeviceInfo(7,AudioDeviceInfo.TYPE_USB_HEADSET);
    final AudioDeviceInfo speaker=new AudioDeviceInfo(12,2);
    final Companion owner=new Companion();
    final Listen listener=new Listen();
    final PocketVoice voice=new PocketVoice();
    final BlockingQueue<short[]> reads=new LinkedBlockingQueue<>();
    final Semaphore ready=new Semaphore(0);
    volatile int opened,started,closed;
    Hardware(){connect(wired);}
    void connect(AudioDeviceInfo d){media.route=Collections.singletonList(d);}
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}

    static final class Track extends AudioTrack {
        // Store source offsets in the FIFO. Draining verifies continuity across
        // a real pause/flush, including samples that were queued but never heard.
        final float[] pcm=new float[RATE*5];
        final ArrayDeque<Integer> fifo=new ArrayDeque<>();
        volatile AudioDeviceInfo sink;
        int head,heard=FIRST,threshold,plays,flushes,writes,partial,blocked;
        int published=FIRST;
        boolean playing;
        int next=FIRST,divisor=1;
        Track(){for(int i=0;i<pcm.length;i++)pcm[i]=.25f+i/400000f;}
        @Override public int getBufferSizeInFrames(){return RATE;}
        @Override public int setStartThresholdInFrames(int n){threshold=n;return n;}
        @Override public boolean setPreferredDevice(AudioDeviceInfo d){sink=d;return true;}
        @Override public synchronized AudioDeviceInfo getRoutedDevice(){return playing?sink:null;}
        @Override public synchronized int getPlaybackHeadPosition(){return head;}
        @Override public synchronized int write(float[] data,int off,int count,int mode){
            check(mode==WRITE_NON_BLOCKING,"blocking output");
            if(playing){
                check(head>0&&sink!=null,"voice before route probe");
                check(next+count<=published,"read past published synthesis");
                if(++writes%5==0){blocked++;return 0;}
                if(count>227){partial++;count=227;}
                divisor=data==pcm?1:Math.round(pcm[next]/data[off]);
                check(divisor==1||divisor==8||divisor==64,"invalid gain");
                for(int i=0;i<count;i++){
                    check(data[off+i]==pcm[next]/divisor,"source offset changed");
                    fifo.add(next++);
                }
            }else{
                check(!playing&&fifo.isEmpty(),"stale queue on restart");
                for(int i=0;i<count;i++){
                    check(data[off+i]==0,"nonzero route probe");
                    fifo.add(-1);
                }
            }
            return count;
        }
        @Override public synchronized void play(){
            check(!playing&&fifo.size()>=threshold&&threshold>0,"insufficient restart buffer");
            check(!fifo.isEmpty()&&Collections.max(fifo)==-1,"audible data on restart");
            plays++;playing=true;
        }
        @Override public synchronized void pause(){playing=false;}
        @Override public synchronized void flush(){
            check(!playing,"flush while playing");
            flushes++;fifo.clear();head=0;next=heard;
        }
        synchronized void drain(int requested){
            while(playing&&requested-->0&&!fifo.isEmpty()){
                int at=fifo.remove();
                if(at>=0){
                    check(heard==at,"expected PCM "+heard+" but heard "+at);
                    heard++;
                }
                head++;
            }
        }
    }
}

// A post is delayed until the UI queue runs, including the real owner checks.
final class Companion {
    private final Handler main=new Handler(Looper.getMainLooper());
    final List<String> events=new ArrayList<>(),drafts=new ArrayList<>();
    volatile boolean foreground=true;
    volatile int id=41,volume=55;
    boolean foreground(){return foreground;}
    boolean current(int turn){return turn==id;}
    int currentVolume(){return volume;}
    void post(int turn,Runnable task){main.post(()->{if(current(turn)&&foreground)task.run();});}
    int heardMs=-1;
    void interruption(String event,int elapsed){events.add(event);if(event.equals("held"))heardMs=elapsed;}
    boolean wholeTurn;
    void interruptionDraft(String words,boolean whole){wholeTurn=whole;drafts.add(words);}
    void send(String kind,String value){
        if(kind.equals("interruption"))events.add(value);
        else throw new AssertionError("unexpected message "+kind);
    }
}

final class Listen {
    CountDownLatch loaded=new CountDownLatch(1);
    Vad vad=new Vad();
    void nextReply(){loaded=new CountDownLatch(1);vad=new Vad();}
    boolean unavailable;
    Vad detector(){loaded.countDown();return unavailable?null:vad;}
}

// Each read starts only after the previous frame has passed through the actual
// adapter and detector. A stop unblocks an outstanding real blocking read.
final class Recorder implements AutoCloseable {
    private final Hardware hw;
    private volatile boolean stopped;
    Recorder(Context context,int rate){
        hw=(Hardware)context;
        Hardware.check(rate==PcmBridge.RATE&&hw.opened++==0,"unexpected microphone open");
    }
    void start(){Hardware.check(hw.granted&&hw.owner.foreground&&hw.owner.volume>0,"invalid start");hw.started++;}
    int read(short[] out)throws IOException{
        hw.ready.release();
        try{
            short[] data=hw.reads.take();
            if(stopped)return 0;
            if(data.length==0)throw new IOException("simulated input failure");
            System.arraycopy(data,0,out,0,data.length);
            return data.length;
        }catch(InterruptedException e){throw new IOException(e);}
    }
    synchronized void stop(){
        if(stopped)return;
        stopped=true;hw.reads.offer(new short[0]);
    }
    public synchronized void close(){stopped=true;hw.closed++;hw.ready.release();}
}

final class PocketVoice {
    static final class AsrFailure extends Exception {}
    final BlockingQueue<float[]> submissions=new LinkedBlockingQueue<>();
    final BlockingQueue<String> answers=new LinkedBlockingQueue<>();
    String recognize(float[] pcm)throws AsrFailure{
        submissions.add(pcm);
        try{return answers.take();}
        catch(InterruptedException e){throw new AsrFailure();}
    }
}
