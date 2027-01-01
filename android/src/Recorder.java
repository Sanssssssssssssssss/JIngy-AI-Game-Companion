package cn.xiaojing.duo;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The production capture source. Only the capture worker opens and releases the device. */
final class Recorder implements AutoCloseable {
    static boolean sharing(Context c){return GameReader.active() || GameProjection.active();}
    static long revision(Context c){return GameReader.active()?GameReader.version():GameProjection.version();}
    static GameProjection.Frame capture(Context c){return GameReader.active()?GameReader.frame():GameProjection.frame();}
    static byte[] image(Context context, GameProjection.Frame frame, boolean watching) {
        return watching && frame != null ? frame.jpeg : null;
    }

    private static final AudioAttributes MEDIA=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
    private static List<AudioDeviceInfo> outputs(AudioManager audio){
        return Build.VERSION.SDK_INT>=33?audio.getAudioDevicesForAttributes(MEDIA):
            java.util.Arrays.asList(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS));
    }
    // A2DP describes a protocol shared by headphones and room speakers.
    private static boolean speakers(List<AudioDeviceInfo> outputs){
        if(Build.VERSION.SDK_INT<33||outputs.isEmpty())return true;
        for(AudioDeviceInfo out:outputs)switch(out.getType()){
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_USB_HEADSET:case AudioDeviceInfo.TYPE_BLE_HEADSET:break;
            default:return true;
        }
        return false;
    }
    static boolean speakers(Context context){
        try{return speakers(outputs(context.getSystemService(AudioManager.class)));}
        catch(RuntimeException e){return true;}
    }
    static boolean mediaPlaying(Context context){
        try{return context.getSystemService(AudioManager.class).isMusicActive();}
        catch(RuntimeException e){return false;}
    }

    // Main thread, one capture only. Device callbacks catch a brief unplug even
    // if the original route returns before recognition. A route can also change
    // between two already connected devices without a hotplug notification.
    static final class MicGuard extends AudioDeviceCallback implements Runnable,AutoCloseable {
        private final Handler main=new Handler(Looper.getMainLooper());
        private final Set<Integer> present=new HashSet<>(),route=new HashSet<>();
        private AudioManager audio;
        private boolean running,review;
        private Runnable onRouteLoss;
        final boolean mute;

        MicGuard(Context context,boolean linked,boolean quick){
            boolean speaker=true;
            try{
                audio=context.getSystemService(AudioManager.class);
                List<AudioDeviceInfo> current=outputs(audio);
                speaker=speakers(current);
                for(AudioDeviceInfo device:current)route.add(device.getId());
                if(quick){
                    if(route.isEmpty()||speaker&&!linked&&audio.isMusicActive())review=true;
                    else{
                        // The first callback also reports devices present at registration.
                        for(AudioDeviceInfo device:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                            present.add(device.getId());
                        running=true;
                        audio.registerAudioDeviceCallback(this,main);
                        main.postDelayed(this,250);
                    }
                }
            }catch(RuntimeException unavailable){requireReview();}
            mute=linked&&speaker;
        }
        void onRouteLoss(Runnable stop){onRouteLoss=stop;}
        private void requireReview(){
            review=true;
            close();
            if(onRouteLoss!=null)onRouteLoss.run();
        }
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices){
            if(!running)return;
            for(AudioDeviceInfo device:devices)if(device.isSink()&&!present.contains(device.getId())){
                requireReview();return;
            }
        }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices){
            if(!running)return;
            for(AudioDeviceInfo device:devices)if(device.isSink()){requireReview();return;}
        }
        private void verify(){
            if(!running)return;
            try{
                List<AudioDeviceInfo> current=outputs(audio);
                if(current.size()!=route.size()||!mute&&speakers(current)&&audio.isMusicActive()){
                    requireReview();return;
                }
                for(AudioDeviceInfo device:current)if(!route.contains(device.getId())){
                    requireReview();return;
                }
            }catch(RuntimeException unavailable){requireReview();}
        }
        @Override public void run(){
            verify();
            if(running)main.postDelayed(this,250);
        }
        boolean review(){return review;}
        boolean finish(){
            verify();
            close();
            return review;
        }
        @Override public void close(){
            if(!running)return;
            running=false;
            main.removeCallbacks(this);
            try{audio.unregisterAudioDeviceCallback(this);}catch(RuntimeException ignored){}
        }
    }
    private AudioRecord input;
    private final int rate,size;
    private boolean communication;
    private AudioEffect noise, echo;
    private volatile boolean stopped;

    Recorder(Context context, int rate) {
        this.rate=rate;
        size=Math.max(rate,AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT));
        communication=mediaPlaying(context)&&speakers(context);
        if(communication)try{input=open(MediaRecorder.AudioSource.VOICE_COMMUNICATION);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){communication=false;}
        if(input==null)input=open(MediaRecorder.AudioSource.VOICE_RECOGNITION);
    }
    private AudioRecord open(int source){
        return new AudioRecord(source,rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,size);
    }

    void start() throws IOException {
        try{begin();}
        catch(IOException|IllegalStateException unsupported){
            if(!communication)throw unsupported;
            releaseDevices();
            input=open(MediaRecorder.AudioSource.VOICE_RECOGNITION);
            begin();
        }
    }
    private void begin() throws IOException {
        if (input.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("话筒没连上。");
        noise = effect(input.getAudioSessionId(), false);
        echo = effect(input.getAudioSessionId(), true);
        input.startRecording();
        if(input.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("话筒没连上。");
    }

    private static AudioEffect effect(int session, boolean echo) {
        AudioEffect fx = null;
        try {
            fx = echo ? AcousticEchoCanceler.create(session) : NoiseSuppressor.create(session);
            if (fx != null) fx.setEnabled(true);
        } catch (RuntimeException ignored) {}
        return fx;
    }

    int read(short[] frame) throws IOException {
        int n = input.read(frame, 0, frame.length);
        if (n < 0 && !stopped) throw new IOException("录音被系统打断了。");
        return n;
    }

    synchronized void stop() {
        if (stopped) return;
        stopped = true;
        try { input.stop(); } catch (IllegalStateException ignored) {}
    }

    @Override public synchronized void close() {
        stopped = true;
        releaseDevices();
    }
    private void releaseDevices(){
        try {
            if (echo != null) echo.release();
        } finally {
            try { if (noise != null) noise.release(); }
            finally { input.release(); }
        }
    }
}
