package cn.xiaojing.duo;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

/** Lab replacement for the production Recorder, which also links screen capture. */
final class Recorder implements AutoCloseable {
    static final class Binding {
        final TrialPermit permit;
        final BooleanSupplier ready;
        final CountDownLatch started=new CountDownLatch(1);
        Binding(TrialPermit permit,BooleanSupplier ready){this.permit=permit;this.ready=ready;}
    }
    static final ThreadLocal<Binding> owner=new ThreadLocal<>();
    private final Binding binding;
    private final AudioRecord input;
    private volatile boolean stopped;

    Recorder(Context context,int rate){
        binding=owner.get();
        if(binding==null||!binding.permit.allowed())throw new IllegalStateException();
        int mono=AudioFormat.CHANNEL_IN_MONO, format=AudioFormat.ENCODING_PCM_16BIT;
        int min=AudioRecord.getMinBufferSize(rate,mono,format);
        if(min<0)throw new IllegalStateException();
        input=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,rate,mono,format,Math.max(min,rate));
    }
    void start()throws IOException{
        if(input.getState()!=AudioRecord.STATE_INITIALIZED||
           !binding.permit.use(binding.ready.getAsBoolean(),input::startRecording)||
           input.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException();
        binding.started.countDown();
    }
    int read(short[] frame)throws IOException{
        if(!binding.permit.allowed()||stopped)return 0;
        int n=input.read(frame,0,frame.length);
        if(n<0&&!stopped)throw new IOException();
        return stopped?0:n;
    }
    synchronized void stop(){
        if(stopped)return;
        stopped=true;
        try{input.stop();}catch(IllegalStateException ignored){}
    }
    @Override public synchronized void close(){stop();input.release();}
}
