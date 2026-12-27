package cn.xiaojing.duo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioTrack;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.Vad;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Compile-only adapter. The host must serialize capture with Speech.listen and
 * supply one live consent/foreground/route lease for this ordinary reply. */
final class AndroidTrial implements AutoCloseable {
    // One decoder per host. No queue behind a slow native decode or a previous trial.
    static final class LocalAsr implements PcmBridge.Decoder,AutoCloseable {
        private final PocketVoice voice;
        private final ThreadPoolExecutor worker=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,
            new SynchronousQueue<>(),r->new Thread(r,"local-interruption"));
        LocalAsr(PocketVoice voice){this.voice=voice;}
        public boolean submit(float[] pcm,Consumer<String> done){
            try{
                worker.execute(()->{
                    String text="";
                    try{text=voice.recognize(pcm);}
                    catch(PocketVoice.AsrFailure unavailable){/* failed short verdict resumes */}
                    finally{Arrays.fill(pcm,0f);}
                    done.accept(text);
                });
                return true;
            }catch(RejectedExecutionException busy){return false;}
        }
        public void close(){worker.shutdownNow();}
    }

    private final Context app;
    private final BooleanSupplier allowed;
    private final AudioTrack track;
    private final PcmBridge bridge;
    private final Vad vad;
    private Recorder mic;
    private boolean started;
    private volatile boolean stopped;
    private static boolean permitted(Context app){
        return app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    // Valid only while already playing. During HOLD the host must invalidate
    // allowed on removal of the captured sink and close this trial immediately.
    private static boolean wired(AudioTrack track){
        AudioDeviceInfo sink=track.getRoutedDevice();
        if(sink==null)return false;
        int type=sink.getType();
        return type==AudioDeviceInfo.TYPE_WIRED_HEADPHONES||type==AudioDeviceInfo.TYPE_WIRED_HEADSET
            ||type==AudioDeviceInfo.TYPE_USB_HEADSET;
    }
    // Called on the capture worker after the ordinary reply has an isolated route.
    // The lease is a thread-safe host snapshot. Never query a WebView on this thread.
    static AndroidTrial open(Context app,boolean consent,BooleanSupplier allowed,Listen listener,
                             LocalAsr local,AudioTrack track,PcmBridge.Policy policy){
        if(policy==null)return null;
        if(!consent||!allowed.getAsBoolean()||!permitted(app)||!wired(track))return null;
        Vad vad=listener.detector();
        if(vad==null)return null;
        AndroidTrial trial=new AndroidTrial(app,consent,allowed,local,track,vad,policy);
        if(!trial.bridge.accepting()){vad.release();return null;}
        return trial;
    }
    private AndroidTrial(Context app,boolean consent,BooleanSupplier allowed,LocalAsr local,AudioTrack track,Vad vad,
                         PcmBridge.Policy policy){
        this.app=app;this.allowed=allowed;this.vad=vad;this.track=track;
        bridge=new PcmBridge(permitted(app),consent,allowed.getAsBoolean()&&wired(track),window->{
            vad.acceptWaveform(window);
            boolean voiced=vad.isSpeechDetected();
            while(!vad.empty())vad.pop();
            return voiced;
        },local,SystemClock::elapsedRealtime,new PcmBridge.Player(){
            public void pause(){track.pause();}
            public void resume(){track.play();}
            public void flush(){track.flush();}
        },policy);
    }
    // Exactly once after open. Only the capture worker owns native release.
    void capture() throws IOException {
        synchronized(this){
            if(started)throw new IllegalStateException("one capture per reply");
            started=true;
        }
        short[] frame=new short[PcmBridge.FRAME];
        try{
            if(stopped||!allowed.getAsBoolean()||!permitted(app))return;
            try(Recorder input=new Recorder(app,PcmBridge.RATE)){
                synchronized(this){
                    if(stopped||!allowed.getAsBoolean()||!permitted(app)||!wired(track))return;
                    input.start();mic=input;
                }
                long limit=SystemClock.elapsedRealtime()+30000;
                while(bridge.accepting()&&allowed.getAsBoolean()&&SystemClock.elapsedRealtime()<limit){
                    int n=input.read(frame);
                    if(n<=0||!allowed.getAsBoolean()||!permitted(app)||!bridge.samples(frame,n))break;
                }
            }
        }finally{
            synchronized(this){mic=null;}
            if(bridge.accepting())close();
            Arrays.fill(frame,(short)0);
            vad.release();
        }
    }
    // Owning player calls before each nonblocking write. HOLD skips writes and
    // mouth updates. CUT exits this reply without posting a delivery receipt.
    PcmBridge.Action poll(){
        if(!allowed.getAsBoolean())close();
        return bridge.poll();
    }
    String localDraft(){return allowed.getAsBoolean()&&permitted(app)?bridge.localDraft():null;}
    public synchronized void close(){
        stopped=true;bridge.close();
        if(mic!=null)mic.stop();
    }
}
