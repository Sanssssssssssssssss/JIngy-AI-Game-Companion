package cn.xiaojing.duo;

import android.media.*;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

final class Speech {
    // Same Hojo preset as 104, with optional phrasing after audible pauses.
    private static final int NEAR=109;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Companion owner;
    private final PocketVoice voice;
    private volatile AudioTrack output;
    private final Listen listener;
    private final Interruption interruption;
    private final LiveDraft live;
    private final ExecutorService capture=Executors.newSingleThreadExecutor();

    Speech(Companion owner,MainActivity context){
        this.owner=owner;
        assets=context.getAssets();
        listener=new Listen(context);
        live=new LiveDraft(context);
        voice=new PocketVoice(context);
        interruption=new Interruption(context,owner,listener,voice,capture);
        live.prepare();
        worker.execute(()->{
            try{prepare(owner.currentVoice());}catch(Exception|LinkageError ignored){ /* Retry when the user speaks. */ }
            try{voice.prepareAsr();}catch(Exception|LinkageError ignored){}
        });
    }
    void warm(int tone){
        worker.execute(()->{
            if(owner.currentVoice()!=tone)return;
            try{prepare(tone);}catch(Exception|LinkageError ignored){ /* Retry on demand. */ }
        });
    }
    // Keep the picker responsive while a different ONNX model is loading.
    void preview(int id,int tone){
        player.execute(()->{
            if(!owner.current(id))return;
            int sampleId=tone==NEAR?104:tone;
            try(java.io.DataInputStream data=new java.io.DataInputStream(assets.open("speech/suxin/preview-"+sampleId+".bin"))){
                int rate=data.readInt(),frames=data.readInt();
                if(rate<16000||rate>48000||frames<=0||frames>rate*5)throw new java.io.IOException();
                byte[] bytes=new byte[frames*Float.BYTES];
                data.readFully(bytes);
                // All four samples use the same line. Preview the real envelope
                // over the bundled, gain-matched Hojo take without waiting for TTS.
                VoiceCurve curve=tone==NEAR?new VoiceCurve(rate,1f,"开心","等一下，这局我也想玩。",true):null;
                Utterance sample=new Utterance(curve,curve==null?frames:frames+rate/4);
                float[] pcm=curve==null?sample.pcm:new float[frames];
                java.nio.ByteBuffer.wrap(bytes).asFloatBuffer().get(pcm);
                sample.rate=rate;
                if(curve==null)sample.frames=frames;
                else sample.append(pcm);
                sample.finish();
                play(id,sample,rate,0,0,null);
            }catch(java.io.IOException e){owner.post(id,()->owner.send("error","试听没播出来。"));}
        });
    }
    void stop(){
        interruption.stop();listener.stop();live.cancel();
        AudioTrack audio=output;
        try{if(audio!=null){audio.pause();audio.flush();}}catch(IllegalStateException ignored){}
    }
    void setVolume(int percent){
        if(percent==0)interruption.stop();
        AudioTrack track=output;
        if(track!=null)try{track.setVolume(percent/100f);}catch(IllegalStateException ignored){}
    }
    void setInterruption(boolean chosen){interruption.choose(chosen);}
    boolean hasLiveHeadset(){return interruption.hasLiveHeadset();}
    void setLiveChat(boolean on){interruption.setLiveChat(on);}
    boolean liveChatAllowed(){return interruption.liveChatAllowed();}
    void finish(){listener.finish();}
    private final ExecutorService player=Executors.newSingleThreadExecutor();
    private final android.content.res.AssetManager assets;
    private HojoVoice hojo;
    private void prepare(int tone) throws Exception{
        if(tone==104||tone==105||tone==NEAR){
            voice.releaseTts();
            if(hojo==null)hojo=new HojoVoice(assets,3);
        }else{
            if(hojo!=null){hojo.close();hojo=null;}
            voice.prepare(tone);
        }
    }
    void close(){
        stop();interruption.close();capture.shutdownNow();live.close();player.shutdownNow();
        worker.execute(()->{voice.close();if(hojo!=null)hojo.close();});
        worker.shutdown();
    }
    // Level-match each speaker before the player's independent volume slider.
    private static float gain(int speaker) {
        switch(speaker){
            case 104: return .78f;
            case 105: return .91f;
            case 106: return 1.52f;
            case 107: return 1.68f;
            case 108: return 1.94f;
            default: return 1.10f;
        }
    }
    // A long sentence can need extra headroom when synthesis approaches real
    // time. Exclude model loading and worker queueing. Stop waiting as soon
    // as a second block is available, even on a very slow first block.
    static int reserveMs(int chars,long firstMs,int frames,int rate){
        if(chars<27)return 0;
        // Credit only time saved below 70% of real time. A fast first
        // decode can cover the normal reserve without a second wait.
        long credit=Math.min(240,Math.max(0,frames*700L/rate-firstMs));
        long slow=Math.max(0,firstMs-frames*900L/rate);
        int weight=Math.max(0,Math.min(20,chars-32));
        return (int)(240-credit+Math.min(360,slow*weight/10));
    }

    // One writer at a time. Audio becomes visible only after the block has been copied.
    private static final class Utterance {
        final float[] pcm;
        final long requested=SystemClock.elapsedRealtime();
        volatile int frames;
        volatile long requiredLead;
        long synthesizing,firstMs;
        int firstFrames,trim;
        final VoiceCurve curve;
        TurnLog.Row timing;
        boolean quickAside,reply;
        Utterance(VoiceCurve curve,int size){this.curve=curve;pcm=new float[size];}
        int rate;
        volatile boolean done,failed;
        private int end;
        void finish(){
            end=VoiceCurve.end(pcm,frames,rate);
            done=true;
        }
        int available(){return done?end:frames;}
        int prebuffer(){return quickAside?rate*4/5:rate;}
        int start(int ready){return VoiceCurve.start(pcm,ready,rate,prebuffer());}
        void append(float[] samples){
            if(timing!=null&&frames==0&&samples.length>0)timing.firstPcm();
            int prior=frames,ready=curve.append(samples,pcm,prior);
            if(prior==0&&ready>0){
                firstFrames=ready;
                trim=start(ready);
                firstMs=SystemClock.elapsedRealtime()-synthesizing;
            }
            // Only trimmed, fully processed samples can cover the next decode.
            requiredLead=Math.max(requiredLead,SystemClock.elapsedRealtime()-requested-Math.max(0,prior-trim)*1000L/rate);
            frames=ready;
        }
    }
    void say(int id,String text,String mood){
        say(id,text,mood,2,0,"");
    }
    void say(int id,String text,String mood,int level,int cut,String tail){
        say(id,text,mood,level,cut,tail,null);
    }
    void say(int id,String text,String mood,int level,int cut,String tail,BooleanSupplier canStart){
        final int tone=owner.currentVoice();
        final int speaker=tone==NEAR?104:tone;
        final boolean expressive=speaker==104||speaker==105;
        final int rate=VoiceCurve.playbackRate(expressive?HojoVoice.RATE:voice.sampleRate(speaker),expressive,mood);
        VoiceCurve curve=new VoiceCurve(rate,gain(speaker),mood,text,tone==NEAR&&expressive,level,cut,tail);
        // Allow up to 300 ms per UTF-16 unit on long replies. The bridge
        // limits voiced text to 240 units, so one buffer stays below 7 MiB.
        int seconds=text.length()<=90?22:3+(Math.min(240,text.length())*3+9)/10;
        Utterance line=new Utterance(curve,24000*seconds);
        // Pair the smaller first block with a shorter player prebuffer. At
        // 48 tokens the first block alone is slightly under a second.
        line.quickAside=(canStart!=null||owner.inCall())&&speaker==104&&expressive&&text.length()<27;
        line.reply=id>=0;
        line.timing=owner.speechRow(id);
        if(line.timing!=null)line.timing.synthesis();
        line.rate=rate;
        worker.execute(()->{
            try{
                if(!owner.current(id)||line.failed)return;
                prepare(speaker);
                if(!owner.current(id)||line.failed)return;
                line.synthesizing=SystemClock.elapsedRealtime();
                if(line.quickAside)hojo.aside(VoiceCurve.prompt(text),()->owner.current(id)&&!line.failed,line::append);
                else if(expressive)hojo.stream(VoiceCurve.prompt(text),speaker,()->owner.current(id)&&!line.failed,
                        line::append,text.length()>=36);
                else line.append(voice.synthesize(text.replace("等会儿","等一下").replace("欸","诶"),mood,speaker));
            }catch(Exception|LinkageError e){
                failMetric(id,"synth",e,line.requested);
                line.failed=true;
            }
            finally{line.finish();}
        });
        player.execute(()->play(id,line,rate,expressive?text.length():0,cut,canStart));
    }
    private void failMetric(int id,String phase,Throwable e,long since){
        StackTraceElement[] trace=e.getStackTrace();
        int location=trace.length>0?Math.max(0,trace[0].getLineNumber()):0;
        String code=e.getClass().getSimpleName().replaceAll("[^A-Za-z0-9_]","");
        owner.post(id,()->owner.speechMetric(phase+"_"+code+"_"+location,since));
    }
    private void play(int id,Utterance line,int rate,int chars,int cut,BooleanSupplier canStart){
        AudioTrack track=null;
        Interruption.Reply duplex=null;
        try{
            // Wait for the first contiguous block.
            int prebuffer=line.prebuffer();
            while(owner.current(id)&&!line.done&&line.frames<prebuffer){
                if(canStart!=null&&!canStart.getAsBoolean()){line.failed=true;return;}
                if(SystemClock.elapsedRealtime()-line.requested>7000)throw new IllegalStateException();
                Thread.sleep(10);
            }
            if(!owner.current(id))return;
            long queuedAt=SystemClock.elapsedRealtime();
            int reserve=reserveMs(chars,line.firstMs,line.firstFrames,rate);
            while(owner.current(id)&&!line.done&&line.frames<rate*3/2
                    &&SystemClock.elapsedRealtime()-queuedAt<reserve){
                if(canStart!=null&&!canStart.getAsBoolean()){line.failed=true;return;}
                Thread.sleep(10);
            }
            if(!owner.current(id))return;
            if(line.failed||line.frames<320)throw new IllegalStateException();
            if(id>=0&&!owner.beforePlayback(id,listener.heard())){line.failed=true;return;}
            // The playback head starts at zero. Translate it back to the same
            // PCM indices used by the director, even after the last block lands.
            int first=line.start(line.frames);
            // A mood adjustment can produce an odd rate. AudioTrack requires whole mono float frames.
            int minBytes=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_FLOAT);
            int buffer=Float.BYTES*Math.max((rate*3+1)/2,(minBytes+Float.BYTES-1)/Float.BYTES);
            if(android.os.Build.VERSION.SDK_INT<31)buffer=Math.min(buffer,Float.BYTES*(line.available()-first));
            track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(buffer).setTransferMode(AudioTrack.MODE_STREAM).build();
            if(android.os.Build.VERSION.SDK_INT>=31)track.setStartThresholdInFrames(Math.min(rate/10,line.available()-first));
            output=track;
            if(line.reply){
                if(canStart!=null&&!canStart.getAsBoolean()){line.failed=true;return;}
                duplex=interruption.bind(id,track,rate,first);
            }
            setVolume(owner.currentVolume());
            int written=first,last=-1,dropouts=0,origin=-1;
            boolean playing=false,pending=false;
            // Keep the original 10.5 seconds for synthesis and startup.
            long timeout=10500L+line.pcm.length/24;
            while(owner.current(id)){
                if(line.failed||SystemClock.elapsedRealtime()-line.requested>timeout)throw new IllegalStateException();
                // Read the native cumulative count before refilling, including
                // the last block. Ignore the normal drain after the final write.
                if(playing&&(!line.done||written<line.available()))dropouts=track.getUnderrunCount();
                int available=line.available();
                if(duplex!=null){
                    if(!duplex.advance(line.pcm,available)){line.failed=true;duplex.cut();return;}
                    if(duplex.waiting()){Thread.sleep(10);continue;}
                    written=duplex.queued();
                    playing=true;
                }else if(written<available){
                    int n=track.write(line.pcm,written,available-written,AudioTrack.WRITE_NON_BLOCKING);
                    if(n<0)throw new IllegalStateException();
                    written+=n;
                }
                if(!owner.current(id))return;
                if(!playing){
                    if(written==first){Thread.sleep(8);continue;}
                    // Never cut a sentence short just because its start window closed.
                    if(canStart!=null&&!canStart.getAsBoolean()){line.failed=true;return;}
                    track.play();playing=true;
                }
                int pos=duplex==null?first+track.getPlaybackHeadPosition():duplex.heard();
                // A short interjection may straddle the last audible frame.
                // Finish its verdict before handing the mic to the next turn.
                if(line.done&&pos>=line.available()-10&&(duplex==null||!duplex.deciding()))break;
                if(pos==first){
                    if(SystemClock.elapsedRealtime()-line.requested>8000)throw new IllegalStateException();
                    if(line.done&&written>=line.available()&&android.os.Build.VERSION.SDK_INT<31){
                        float[] silence=new float[960];
                        track.write(silence,0,silence.length,AudioTrack.WRITE_NON_BLOCKING);
                    }
                    Thread.sleep(8);continue;
                }
                if(last<0&&id>=0){
                    if(line.timing!=null)line.timing.playhead();
                    origin=pos;
                    String cadence=line.done?VoiceCurve.cadence(line.pcm,pos,line.available(),rate):"";
                    pending=cadence.isEmpty();
                    owner.post(id,()->{owner.speechMetric("tts",line.requested);owner.started(cadence);});
                    if(duplex!=null)duplex.start(pos);
                }
                // Share one measured turn as soon as its block is ready. A
                // long sentence can still be synthesizing when the face moves.
                if(cut>0&&origin>=0){
                    int frame=line.curve.turnFrame();
                    if(frame>pos&&frame<line.available()){
                        String mark=cut+"|"+(frame-origin)*1000L/rate;
                        owner.post(id,()->owner.send("voiceTurn",mark));
                        cut=0;
                    }
                }
                if(pending&&line.done){
                    // Streaming starts before the last clause is synthesized. Send
                    // its timing once, relative to the original playback head.
                    String sync=(pos-origin)*1000L/rate+"|"+VoiceCurve.cadence(line.pcm,origin,line.available(),rate);
                    owner.post(id,()->owner.send("cadence",sync));
                    pending=false;
                }
                double energy=0;
                int end=Math.min(available,pos+rate/18);
                for(int i=pos;i<end;i++)energy+=line.pcm[i]*line.pcm[i];
                double rms=Math.sqrt(energy/Math.max(1,end-pos));
                int shape=rms<.007?0:rms<.045?1:rms<.11?2:3;
                if(shape!=last){last=shape;owner.post(id,()->{if(id<0)owner.send("ackMouth",String.valueOf(shape));else owner.mouth(String.valueOf(shape));});}
                Thread.sleep(duplex!=null?12:!line.done&&written-pos<rate/7?10:42);
            }
            if(duplex!=null)duplex.done();
            int gaps=dropouts;
            owner.post(id,()->{
                if(id<0){owner.progressEnded(!line.failed);return;}
                owner.playbackMetric(gaps,line.requiredLead,(line.available()-first)*1000L/rate);
                owner.speechMetric(gaps==0?"played":"underrun",line.requested);
                owner.send("end","");
            });
        }catch(Exception|LinkageError e){
            if(!line.failed)failMetric(id,"audio",e,line.requested);
            line.failed=true;
            if(id<0)owner.post(id,()->owner.progressEnded(false));
            else owner.post(id,()->owner.send("error","声音中断了，点台词可以重听。"));
        }finally{
            if(duplex!=null)duplex.done();
            output=null;
            if(track!=null){try{track.pause();track.flush();}catch(IllegalStateException ignored){}track.release();}
        }
    }
    private volatile boolean held;
    void hold(boolean value){held=value;}

    /** Only the same frozen PCM may reuse a correction. Neither the text nor the
     * recording endpoint is committed by the speculative job. */
    private final class Correction {
        final int id;
        float[] frozen;
        FutureTask<String> job;
        Correction(int id){this.id=id;}
        void start(float[] pcm){
            if(!owner.current(id))return;
            if(job!=null)job.cancel(false);
            frozen=pcm;
            job=new FutureTask<>(()->owner.current(id)?voice.recognize(pcm):"");
            worker.execute(job);
        }
        boolean agrees(float[] pcm) {
            if(job==null||frozen!=pcm||!job.isDone()||job.isCancelled())return false;
            try{return VoicePause.agrees(live.preview(),job.get());}
            catch(InterruptedException e){Thread.currentThread().interrupt();return false;}
            catch(ExecutionException|java.util.concurrent.CancellationException e){return false;}
        }
        String finish(float[] pcm) throws Exception {
            if(job==null || frozen!=pcm){
                if(job!=null)job.cancel(false);
                return voice.recognize(pcm);
            }
            // If the TTS worker is still busy, run the pending job here exactly once.
            job.run();
            try{return job.get();}
            catch(ExecutionException failure){
                if(failure.getCause() instanceof PocketVoice.AsrFailure)
                    throw (PocketVoice.AsrFailure)failure.getCause();
                throw failure;
            }
        }
    }
    // The second pass can fail or contradict the first. Always offer the
    // complete utterance and make the player choose before sending.
    private void alternative(int id,float[] audio,int overlap,String full){
        if(overlap<=0||!owner.current(id)||full.isEmpty())return;
        int from=VoicePause.afterTail(audio,overlap);
        if(from==0)return;
        float[] later=Arrays.copyOfRange(audio,from,audio.length);
        try{
            String value=voice.recognize(later);
            if(!value.isEmpty()&&!value.equals(full)){
                // Only suggest the later reading first when it starts well
                // beyond the opening burst (including the 140 ms margin).
                String event=from>=(140+600)*16?"afterPause":"separated";
                owner.post(id,()->owner.send(event,value));
            }
        }catch(PocketVoice.AsrFailure ignored){}
    }
    void listen(int id,boolean auto,boolean quick){
        listen(id,auto,quick,null);
    }
    void stopInput(){
        listener.stop();
        live.cancel();
    }
    void listen(int id,boolean auto,boolean quick,Companion.ChatInput input){
        TurnLog.Row timing=input==null?owner.speechRow(id):null;
        BooleanSupplier valid=()->owner.current(id)&&(input==null||input.valid());
        java.util.function.Consumer<Runnable> post=action->owner.post(id,()->{
            if(valid.getAsBoolean())action.run();
        });
        java.util.function.BiConsumer<String,String> send=input==null?owner::send:input::emit;
        capture.execute(()->{
            if(!valid.getAsBoolean())return;
            boolean restored=false;
            try{
                Listen.SoftReply soft=new Listen.SoftReply();
                Correction correction=new Correction(id);
                java.util.concurrent.atomic.AtomicLong readyAt=new java.util.concurrent.atomic.AtomicLong();
                live.begin(part->{
                    if(listener.heard()){
                        if(timing!=null)timing.partial();
                        int first=listener.firstSoundMs();
                        post.accept(()->{
                            if(input!=null)input.onset();
                            else owner.firstSound(readyAt.get(),first);
                            send.accept("partial",part);
                        });
                    }
                    else soft.update(part);
                });
                if(!valid.getAsBoolean())return;
                // Mute and capture in parallel. Timestamp before opening so device
                // startup latency can only make the overlap check more cautious.
                long opened=SystemClock.elapsedRealtime();
                float[] audio=listener.record(valid,auto,
                    level->{
                        if(input!=null&&!listener.heard())return;
                        post.accept(()->{
                            if(input!=null)input.onset();
                            send.accept("level",Integer.toString(level));
                        });
                    },live::add,
                    ()->{readyAt.set(SystemClock.elapsedRealtime());post.accept(()->send.accept("listening",""));},()->held,soft,correction::start,
                    quick?pcm->owner.fastMic(opened,listener.firstSoundMs())&&correction.agrees(pcm):null,
                    quick?()->owner.fastMic(opened,listener.firstSoundMs())?live.preview():null:null,input!=null);
                int onset=listener.firstSoundMs();
                if(!valid.getAsBoolean())return;
                if(timing!=null)timing.recorded(readyAt.get(),onset,listener.lastVoiceMs());
                if(input==null)post.accept(()->owner.firstSound(readyAt.get(),onset));
                else if(audio.length>0)post.accept(input::onset);
                int overlap=owner.recorded(id,opened,onset,listener.earlyOnly(),input);
                restored=true;
                if(!valid.getAsBoolean())return;
                long start=SystemClock.elapsedRealtime();
                if(input==null||audio.length>0)post.accept(()->send.accept("recognizing",""));
                live.endInput();
                if(!valid.getAsBoolean())return;
                try{
                    if(audio.length==0){
                        // A quick manual stop can precede the first partial. Flush once.
                        String words=soft.available()?Listen.SoftReply.candidate(live.finish(240)):"";
                        if(!soft.available())live.cancel();
                        if(!valid.getAsBoolean())return;
                        float[] clip=soft.clip(words);
                        String checked=clip.length==0?"":voice.recognize(clip);
                        boolean matched=!words.isEmpty()&&words.equals(Listen.SoftReply.candidate(checked));
                        post.accept(()->{
                            if(input==null)owner.speechMetric(matched?"asr_soft":"asr_NO_AUDIO",start);
                            if(matched)send.accept("preview",checked);
                            else send.accept("quiet","没听到说话声。");
                        });
                        return;
                    }
                    String finalText=correction.finish(audio);
                    // Zipformer flushes the last syllables in parallel with SenseVoice.
                    // The last on-screen partial often predates that flush.
                    // A speculative correction can already be done while the
                    // stream is still flushing. Wait for the same final vote
                    // as a soft reply in a call, without delaying a ready one.
                    LiveDraft.Reading candidate=live.finishReading(input==null?45:240);
                    alternative(id,audio,overlap,finalText);
                    post.accept(()->{
                        if(input==null||!input.ahead)owner.speechMetric("asr",start);
                        if(!candidate.complete||input!=null&&listener.lastVoiceMs()>=29500)send.accept("reviewMic","");
                        if(!candidate.text.isEmpty())send.accept("candidate",candidate.text);
                        send.accept("draft",finalText);
                    });
                }catch(PocketVoice.AsrFailure e){
                    boolean heard=audio.length>0 && listener.heard();
                    String draft=heard?live.finish():"";
                    if(!heard)live.cancel();
                    post.accept(()->{
                        if(input==null||!input.ahead)owner.speechMetric("asr_"+e.reason,start);
                        if(!heard)send.accept("quiet","没听到说话声。");
                        else send.accept("preview",draft);
                    });
                }
            }catch(Exception|LinkageError e){
                live.cancel();
                post.accept(()->send.accept("error","话筒中断了，听到的字留在输入框里。"));
            }finally{
                if(!restored&&valid.getAsBoolean())owner.recorded(id,0,-1,false,input);
            }
        });
    }
}
