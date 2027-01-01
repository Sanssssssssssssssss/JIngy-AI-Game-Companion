package cn.xiaojing.duo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/** Foreground, one wired route, opt in again after any loss of authority. */
final class Interruption extends AudioDeviceCallback implements AutoCloseable {
    private final Context app;
    private final AudioManager media;
    private final Companion owner;
    private final Listen listen;
    private final ExecutorService capture;
    private final AndroidTrial.LocalAsr decoder;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile AudioDeviceInfo sink;
    private volatile boolean liveChat;
    private volatile long generation;
    // A system route change may keep the previous headset connected.
    private final Runnable checkRoute=new Runnable(){
        @Override public void run(){
            AudioDeviceInfo d=sink;
            if(d==null)return;
            AudioDeviceInfo now=current();
            if(!permitted())revoke("denied");
            else if(now==null||now.getId()!=d.getId())revoke("wired");
            else main.postDelayed(this,750);
        }
    };
    private volatile Reply active;
    private static final AudioAttributes MEDIA=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();

    Interruption(Context context,Companion owner,Listen listen,PocketVoice voice,ExecutorService capture){
        app=context.getApplicationContext();
        media=app.getSystemService(AudioManager.class);
        this.owner=owner;this.listen=listen;this.capture=capture;
        decoder=new AndroidTrial.LocalAsr(voice);
    }
    private boolean permitted(){
        return app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    // A connected device need not be the output. Require one actual media sink.
    private AudioDeviceInfo current(){
        if(Build.VERSION.SDK_INT<33)return null;
        try{
            List<AudioDeviceInfo> devices=media.getAudioDevicesForAttributes(MEDIA);
            if(devices.size()!=1)return null;
            AudioDeviceInfo d=devices.get(0);
            switch(d.getType()){
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_USB_HEADSET:return d;
            }
        }catch(RuntimeException unavailable){/* manual */}
        return null;
    }
    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed){
        AudioDeviceInfo selected=sink;
        if(selected!=null)for(AudioDeviceInfo d:removed)if(d.getId()==selected.getId()){
            revoke("wired");return;
        }
    }
    private void revoke(String why){
        sink=null;
        liveChat=false;
        main.removeCallbacks(checkRoute);
        stop();
        try{media.unregisterAudioDeviceCallback(this);}catch(RuntimeException ignored){}
        owner.send("interruption",why);
    }
    void choose(boolean on){
        choose(on,false);
    }
    boolean hasLiveHeadset(){return current()!=null;}
    boolean liveChatAllowed(){
        AudioDeviceInfo d=sink;
        if(!liveChat||d==null||!permitted()||!owner.foreground())return false;
        AudioDeviceInfo now=current();
        return now!=null&&now.getId()==d.getId()&&liveChat&&d==sink;
    }
    void setLiveChat(boolean on){
        if(!on&&sink==null){owner.send("interruption","off");return;}
        choose(on,true);
    }
    private void choose(boolean on,boolean live){
        if(!on){if(sink!=null)revoke("off");return;}
        if(sink!=null){
            if(liveChat!=live){stop();liveChat=live;}
            if(live&&!liveChatAllowed()){revoke(permitted()?"wired":"denied");return;}
            owner.send("interruption","on");return;
        }
        if(!permitted()){owner.send("interruption","denied");return;}
        AudioDeviceInfo d=current();
        if(d==null){owner.send("interruption","wired");return;}
        try{media.registerAudioDeviceCallback(this,main);}
        catch(RuntimeException unavailable){owner.send("interruption","wired");return;}
        liveChat=live;sink=d;main.postDelayed(checkRoute,750);
        owner.send("interruption","on");
    }
    void stop(){
        generation++; // Revoke queued drafts even after the player released its track.
        Reply r=active;
        if(r!=null)r.close();
    }
    public void close(){choose(false);decoder.close();}
    Reply bind(int id,AudioTrack track,int rate,int first){
        AudioDeviceInfo d=sink;
        if(d==null||id<0||owner.currentVolume()==0)return null;
        Reply r=new Reply(d,id,track,rate);
        active=r;
        try{
            track.setStartThresholdInFrames(Math.min(track.getBufferSizeInFrames(),rate/32));
            if(!r.connected()||!r.permit.allowed()||!track.setPreferredDevice(d)||!r.playback.start(true,first))r.lost();
            else r.prepare();
        }catch(RuntimeException unavailable){r.lost();}
        return r;
    }

    final class Reply implements TrialPermit.Output,AutoCloseable {
        private final AudioDeviceInfo selected;
        private final boolean overlap=liveChat;
        private final long lease=generation;
        private final int id,block,rate;
        private int origin;
        private final AudioTrack track;
        private final float[] silence;
        private final TrialPermit permit;
        private final TrialPermit.Playback playback;
        private volatile AndroidTrial trial;
        private volatile boolean listening;
        private boolean held,completed;
        private boolean detached;
        private long nextCheck;

        Reply(AudioDeviceInfo d,int id,AudioTrack track,int rate){
            selected=d;this.id=id;this.track=track;this.rate=rate;
            block=Math.max(1,rate/(overlap?50:32));
            silence=new float[Math.min(rate/20,track.getBufferSizeInFrames())];
            permit=new TrialPermit(d.getId(),true,()->lease==generation&&selected==sink&&owner.foreground()&&owner.current(id)&&permitted());
            playback=permit.new Playback(this,SystemClock::elapsedRealtime,overlap?block:0);
        }
        public int startSilence(){
            if(write(silence,0,silence.length)!=silence.length)return 0;
            track.play();return silence.length;
        }
        public int head(){return track.getPlaybackHeadPosition();}
        public int routed(){
            AudioDeviceInfo d=track.getRoutedDevice();
            return d==null?0:d.getId();
        }
        public void pause(){track.pause();}
        public void flush(){track.flush();}
        public int write(float[] samples,int offset,int count){
            return track.write(samples,offset,count,AudioTrack.WRITE_NON_BLOCKING);
        }
        private boolean connected(){
            AudioDeviceInfo d=current();
            return d!=null&&d.getId()==selected.getId();
        }
        private void lost(){
            close();
            main.post(()->{
                if(lease==generation&&sink==selected)revoke(permitted()?"wired":"denied");
            });
        }
        private void event(String name){
            // Snapshot on the writer, before a queued resume or route change.
            int elapsed="held".equals(name)?(int)(Math.max(0,heard()-origin)*1000L/rate):-1;
            owner.post(id,()->{
                // A delayed UI callback can outlive off → on within the same reply.
                // Retire interrupted playback even when the capture lease expired.
                if(lease==generation&&sink==selected)owner.interruption(name,elapsed);
                else if("cut".equals(name)||"stopped".equals(name))owner.interruption("stopped",-1);
            });
        }
        // Load VAD during the silent route probe. Only the first audible
        // frame can open a recorder, on the same queue as manual dictation.
        private final CountDownLatch audible=new CountDownLatch(1);
        void start(int firstAudible){origin=firstAudible;audible.countDown();}
        private boolean ready(){
            try{
                return audible.await(1200,TimeUnit.MILLISECONDS)&&permit.allowed()&&connected()&&routed()==permit.sink;
            }catch(InterruptedException cancelled){
                Thread.currentThread().interrupt();
                return false;
            }
        }
        private void prepare(){
            capture.execute(()->{
                try{
                    if(!permit.allowed())return;
                    // When ducking, the track remains routed and verified on
                    // each write. A paused-track media probe cannot run then.
                    AndroidTrial input=AndroidTrial.open(app,true,permit::allowed,listen,decoder,track,playback,
                        PcmBridge.Policy.EARLY_ACK,overlap?null:()->!connected(),this::ready);
                    if(input==null)return;
                    trial=input;
                    input.capture(()->{listening=true;event("listening");});
                }catch(Exception|LinkageError unavailable){
                    // A failed microphone must not take an ordinary answer with it.
                    // capture() releases its detector and detaches the input.
                }
            });
        }
        private PcmBridge.Action poll(){
            AndroidTrial t=trial;
            if(t==null)return PcmBridge.Action.PLAY;
            return t.poll();
        }
        int queued(){return playback.queued();}
        int heard(){return playback.heard();}
        boolean waiting(){return held||playback.probing();}
        boolean deciding(){return playback.ducked();}
        boolean advance(float[] samples,int available){
            long now=SystemClock.elapsedRealtime();
            boolean connected=now<nextCheck||connected();
            boolean ducked=playback.ducked();
            if(now>=nextCheck)nextCheck=now+80;
            if(!playback.step(connected,this::poll,samples,Math.min(available,playback.heard()+block*4),block)){
                if(active==this)lost();
                return false;
            }
            if(playback.action()==PcmBridge.Action.CUT){
                // A short command can go straight from ducking to a cut.
                // Freeze the mouth at the actual stop, not at the onset.
                if(overlap&&!held&&listening){held=true;event("held");}
                return false;
            }
            boolean pause=playback.action()==PcmBridge.Action.HOLD;
            if(!ducked&&playback.ducked())event("duck");
            if(ducked&&!playback.ducked()&&!pause)event("unduck");
            if(!held&&pause){held=true;event("held");}
            if(held&&!pause&&!playback.probing()&&playback.audible()){held=false;event("resumed");}
            AndroidTrial t=trial;
            if(!detached&&t!=null&&t.manualOnly()&&!held){
                detached=true;
                if(listening)event("done");
            }
            return true;
        }
        void cut(){
            AndroidTrial input=trial;
            if(input!=null&&playback.action()==PcmBridge.Action.CUT&&permit.allowed()&&listening){
                event("cut");
                String words=playback.finishCut(SystemClock.elapsedRealtime()+15000,this::connected,
                        input::takeCut,()->SystemClock.sleep(20));
                if(words==null&&active==this)lost();
                if(words!=null&&words.isEmpty()&&!input.stopCommand()&&permit.allowed())event("missed");
                if(words!=null&&!words.isEmpty()&&permit.allowed()){
                    owner.post(id,()->{
                        if(lease!=generation||sink!=selected||!owner.foreground()||owner.currentVolume()==0)return;
                        if(!permitted())revoke("denied");
                        else if(!connected())revoke("wired");
                        else owner.interruptionDraft(words,input.wholeTurn());
                    });
                }
            }else event("stopped");
            done();
        }
        void done(){
            close();
            if(!completed&&!detached&&listening)event("done");
            completed=true;
        }
        public void close(){
            synchronized(permit){
                if(active==this){
                    permit.cancel();audible.countDown();
                    try{track.pause();track.flush();}catch(IllegalStateException ignored){}
                    active=null;
                }
            }
            AndroidTrial input=trial;
            if(input!=null)input.close();
        }
    }
}
