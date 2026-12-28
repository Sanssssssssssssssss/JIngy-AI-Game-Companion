package cn.xiaojing.duo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.SystemClock;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One player worker and one capture worker for a single interruptible reply. */
final class LabSession {
    private static final String DEMO="路边那家小店还亮着灯，我们可以先去补给，再绕过前面的石桥，看看山顶上的风景。";
    final boolean manual;
    private final Context app;
    private final AudioManager audio;
    private final AudioDeviceInfo sink;
    private final PocketVoice voice;
    private final Listen listen;
    private final Consumer<String> status;
    private final TrialPermit permit;
    private final Recorder.Binding binding;
    private volatile AndroidTrial trial;
    private volatile boolean released,captureFailed;
    private AudioTrack track;
    private TrialPermit.Playback playback;

    LabSession(Context context,AudioDeviceInfo sink,PocketVoice voice,boolean manual,
               BooleanSupplier foreground,Consumer<String> status){
        app=context.getApplicationContext();
        audio=app.getSystemService(AudioManager.class);
        this.sink=sink;this.voice=voice;this.manual=manual;this.status=status;
        listen=new Listen(app);
        permit=new TrialPermit(sink.getId(),true,()->foreground.getAsBoolean()&&permitted(app));
        binding=new Recorder.Binding(permit,()->connected()&&(manual?!released:routed()==permit.sink));
    }
    static boolean permitted(Context app){
        return app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    static AudioDeviceInfo wired(AudioManager audio,int id){
        for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            if(!d.isSink()||(id!=0&&d.getId()!=id))continue;
            int t=d.getType();
            if(t==AudioDeviceInfo.TYPE_WIRED_HEADPHONES||t==AudioDeviceInfo.TYPE_WIRED_HEADSET||
               t==AudioDeviceInfo.TYPE_USB_HEADSET)return d;
        }
        return null;
    }
    private boolean connected(){return wired(audio,permit.sink)!=null;}
    private int routed(){
        AudioDeviceInfo routed=track.getRoutedDevice();
        return routed==null?0:routed.getId();
    }
    boolean removed(int id){return permit.removed(id);}
    void finishPress(){
        released=true;
        listen.finish();
    }
    void cancel(){
        permit.cancel();
        synchronized(this){
            if(track!=null){
                try{track.pause();track.flush();}catch(IllegalStateException ignored){}
            }
        }
        listen.stop();
        AndroidTrial current=trial;
        if(current!=null)current.close();
    }
    String run(){
        try{
            if(!permit.allowed()||!connected())return "测试已结束";
            return manual?record():speak();
        }catch(Exception|LinkageError e){
            return "测试已停止，请检查耳机、话筒和本机语音包";
        }finally{
            cancel();
            synchronized(this){
                if(track!=null){track.release();track=null;}
            }
        }
    }
    private String record()throws Exception{
        if(released)return "按住说话，松开后识别";
        float[] samples;
        Recorder.owner.set(binding);
        try{
            samples=listen.record(permit::allowed,false,null,null,
                ()->{if(released)listen.finish();else status.accept("正在听，松开后本机识别");},()->!released);
        }finally{Recorder.owner.remove();}
        try{
            if(!permit.allowed()||samples.length==0)return "没有听清，请按住再说一次";
            status.accept("正在本机识别");
            String text=voice.recognize(samples);
            return permit.allowed()?"本机识别　"+text:"测试已结束";
        }catch(PocketVoice.AsrFailure missed){return "没有听清，请按住再说一次";}
        finally{Arrays.fill(samples,0f);}
    }
    private void prepareTrack()throws IOException{
        int hz=voice.sampleRate(),mono=AudioFormat.CHANNEL_OUT_MONO,pcm=AudioFormat.ENCODING_PCM_FLOAT;
        int min=AudioTrack.getMinBufferSize(hz,mono,pcm);
        if(min<=0)throw new IOException();
        AudioTrack player=new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(hz).setChannelMask(mono).setEncoding(pcm).build())
            .setBufferSizeInBytes(Math.max(min,hz/8*4)).setTransferMode(AudioTrack.MODE_STREAM).build();
        synchronized(this){track=player;}
        if(!player.setPreferredDevice(sink))throw new IOException();
        // Reuse this silence on every restart. AudioTrack.flush resets the playback head.
        float[] silence=new float[player.getBufferSizeInFrames()];
        playback=permit.new Playback(new TrialPermit.Output(){
            public int startSilence(){
                // A short write may never reach the platform's start threshold.
                int n=write(silence,0,silence.length);
                if(n!=silence.length)return 0;
                player.play();
                return n;
            }
            public int routed(){return LabSession.this.routed();}
            public int head(){return player.getPlaybackHeadPosition();}
            public int write(float[] data,int offset,int n){
                return player.write(data,offset,n,AudioTrack.WRITE_NON_BLOCKING);
            }
            public void pause(){player.pause();}
            public void flush(){player.flush();}
        },SystemClock::elapsedRealtime);
        if(!playback.start(connected()))throw new IOException();
        while(permit.allowed()){
            if(playback.ready())return;
            SystemClock.sleep(10);
        }
        throw new IOException();
    }
    private void capture(AndroidTrial current){
        Recorder.owner.set(binding);
        try{current.capture();}
        catch(Exception|LinkageError error){captureFailed=true;cancel();}
        finally{Recorder.owner.remove();}
    }
    private String speak()throws Exception{
        status.accept("正在准备本机语音，暂未开麦");
        voice.prepareAsr();
        if(!permit.allowed())return "测试已结束";
        float[] spoken=voice.synthesize(DEMO);
        try(AndroidTrial.LocalAsr decoder=new AndroidTrial.LocalAsr(voice)){
            if(!permit.allowed())return "测试已结束";
            // This check precedes playback, including the route priming silence.
            if(audio.isMusicActive())return "有其他声音，先点「日常按键」再按住说话";
            prepareTrack();
            AndroidTrial current=AndroidTrial.open(app,true,permit::allowed,listen,decoder,track,playback,PcmBridge.Policy.EARLY_ACK);
            if(current==null)return "未确认耳机输出或本机语音不可用";
            trial=current;
            // Even an immediately revoked trial runs capture() exactly once to release its VAD.
            Thread reader=new Thread(()->capture(current),"lab-mic");
            reader.start();
            try{
                if(!binding.started.await(1500,TimeUnit.MILLISECONDS)||!permit.allowed())
                    return "录音未就绪，已停止";
                return play(spoken);
            }finally{
                cancel();
                reader.join();
            }
        }finally{Arrays.fill(spoken,0f);}
    }
    private String play(float[] spoken){
        long deadline=SystemClock.elapsedRealtime()+25000;
        status.accept("正在播放和收音，可以说「嗯」或「暂停」");
        Supplier<PcmBridge.Action> poll=trial::poll;
        boolean diverted=false;
        while(permit.allowed()&&SystemClock.elapsedRealtime()<deadline){
            boolean held=playback.action()==PcmBridge.Action.HOLD;
            boolean probing=playback.probing();
            if(!playback.step(!(held||probing)||connected(),poll,spoken))return "耳机输出改变，已停止";
            PcmBridge.Action action=playback.action();
            if(action==PcmBridge.Action.CUT){
                status.accept("停下了，等你说完");
                String text=playback.finishCut(deadline,this::connected,trial::takeCut,()->SystemClock.sleep(10));
                if(captureFailed)return "话筒不可用，已停止";
                if(text==null||!permit.allowed())return "测试已停止";
                if(trial.manualOnly())return "有其他声音，先点「日常按键」再按住说话";
                return text.isEmpty()?"本轮播放已中断":"本机识别　"+text;
            }
            if(trial.manualOnly()){
                if(!diverted)status.accept("这句继续播，话筒已关");
                diverted=true;
            }else if(!held&&action==PcmBridge.Action.HOLD)status.accept("已暂缓，正在听你说");
            else if(held&&playback.probing())status.accept("正在确认耳机输出，仍在收音");
            else if((held||probing)&&action==PcmBridge.Action.PLAY&&!playback.probing())
                status.accept("已从暂停处继续播放和收音");
            if(playback.finished(spoken.length))return diverted?"先点「日常按键」再按住说话":"播放完毕，话筒已关闭";
            SystemClock.sleep(10);
        }
        return "测试已停止";
    }
}
