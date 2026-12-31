package cn.xiaojing.duo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioTrack;
import android.media.AudioManager;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.Vad;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Android PCM adapter. The host must serialize capture with Speech.listen and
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
    // The owner must discard queued speech on pause and verify the route with
    // silence on every resume. An AudioTrack.play() alone can expose buffered PCM.
    static AndroidTrial open(Context app,boolean consent,BooleanSupplier allowed,Listen listener,
                             LocalAsr local,AudioTrack track,PcmBridge.Player player,PcmBridge.Policy policy){
        AudioManager media=app.getSystemService(AudioManager.class);
        return open(app,consent,allowed,listener,local,track,player,policy,media::isMusicActive,()->true);
    }
    static AndroidTrial open(Context app,boolean consent,BooleanSupplier allowed,Listen listener,
                             LocalAsr local,AudioTrack track,PcmBridge.Player player,PcmBridge.Policy policy,
                             BooleanSupplier interference,BooleanSupplier ready){
        if(policy==null||player==null)return null;
        if(!consent||!allowed.getAsBoolean()||!permitted(app))return null;
        Vad vad=listener.detector();
        if(vad==null)return null;
        boolean retained=false;
        try{
            if(!ready.getAsBoolean()||!allowed.getAsBoolean()||!permitted(app)||!wired(track))return null;
            AndroidTrial trial=new AndroidTrial(app,consent,allowed,local,track,player,vad,policy,interference);
            retained=trial.bridge.accepting();
            return retained?trial:null;
        }finally{if(!retained)vad.release();}
    }
    private AndroidTrial(Context app,boolean consent,BooleanSupplier allowed,LocalAsr local,AudioTrack track,
                         PcmBridge.Player player,Vad vad,PcmBridge.Policy policy,BooleanSupplier interference){
        this.app=app;this.allowed=allowed;this.vad=vad;this.track=track;
        bridge=new PcmBridge(permitted(app),consent,allowed.getAsBoolean()&&wired(track),window->{
            vad.acceptWaveform(window);
            boolean voiced=vad.isSpeechDetected();
            while(!vad.empty())vad.pop();
            return voiced;
        },local,SystemClock::elapsedRealtime,player,policy,interference);
    }
    // Exactly once after open. Only the capture worker owns native release.
    void capture() throws IOException {capture(()->{});}
    void capture(Runnable listening) throws IOException {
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
                    input.start();mic=input;listening.run();
                }
                long limit=SystemClock.elapsedRealtime()+30000;
                while(bridge.accepting()&&allowed.getAsBoolean()&&SystemClock.elapsedRealtime()<limit){
                    int n=input.read(frame);
                    if(n<=0||!allowed.getAsBoolean()||!permitted(app)||!bridge.samples(frame,n))break;
                }
            }
        }finally{
            synchronized(this){mic=null;}
            bridge.inputEnded();
            Arrays.fill(frame,(short)0);
            vad.release();
        }
    }
    // Owning player calls before each nonblocking write. HOLD skips writes and
    // mouth updates. CUT ends playback only. Keep the reader until takeCut()
    // finishes the local turn or the host revokes its lease.
    PcmBridge.Action poll(){
        if(!allowed.getAsBoolean())close();
        return bridge.poll();
    }
    boolean manualOnly(){return bridge.manualOnly();}
    boolean stopCommand(){return bridge.stopCommand();}
    boolean wholeTurn(){return bridge.wholeTurn();}
    String takeCut(){return allowed.getAsBoolean()&&permitted(app)?bridge.takeCut():"";}
    public synchronized void close(){
        stopped=true;bridge.close();
        if(mic!=null)mic.stop();
    }
}
