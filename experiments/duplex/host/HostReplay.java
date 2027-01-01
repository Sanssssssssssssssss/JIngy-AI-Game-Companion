package cn.xiaojing.duo;

import android.media.AudioDeviceInfo;
import android.os.Handler;
import android.os.SystemClock;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import static cn.xiaojing.duo.Hardware.*;

/** Synthetic PCM through the production adapter, without sockets, JNI or devices. */
public final class HostReplay implements AutoCloseable {
    private final Hardware hw=new Hardware();
    private final Companion owner=hw.owner;
    private Track track=new Track();
    private final ExecutorService capture=Executors.newSingleThreadExecutor(r->new Thread(r,"capture"));
    private final ExecutorService player=Executors.newSingleThreadExecutor(r->new Thread(r,"player"));
    private final Interruption host=new Interruption(hw,owner,hw.listener,hw.voice,capture);
    private Interruption.Reply reply;
    private Future<?> cutting;
    private int submitted;
    private long samples;

    private static <T> T await(Future<T> f)throws Exception{return f.get(3,TimeUnit.SECONDS);}
    private void play(Runnable r)throws Exception{await(player.submit(r));}
    private void idle()throws Exception{await(capture.submit(()->{}));}
    private void ready()throws Exception{
        check(hw.ready.tryAcquire(2,TimeUnit.SECONDS),"capture failed to reach its next read");
    }
    private void events(String... expected){
        Handler.drain();
        check(owner.events.equals(Arrays.asList(expected)),"events "+owner.events+" expected "+Arrays.toString(expected));
    }
    private void volume(int percent){
        owner.volume=percent;
        if(percent==0)host.stop(); // Speech.setVolume
    }
    private void bind()throws Exception{bind(false);}
    private void bind(boolean live)throws Exception{
        if(live){
            check(host.hasLiveHeadset()&&!host.liveChatAllowed(),"live mic before consent");
            host.setLiveChat(true);
            check(host.liveChatAllowed(),"live mic not granted");
        }else host.choose(true);
        reply=await(player.submit(()->host.bind(owner.id,track,RATE,FIRST)));
        check(reply!=null&&hw.listener.loaded.await(1,TimeUnit.SECONDS),"route or detector unavailable");
        track.published=FIRST+739;
        tick();
        check(reply.waiting()&&track.writes==0&&hw.opened==0,"voice before silent playback head");
    }
    // Single producer, like Speech.play: release the reader only after the first
    // audible position. A cut runs on this same writer until capture completes.
    private void tick()throws Exception{
        if(cutting==null&&!await(player.submit(()->reply.advance(track.pcm,track.published)))){
            cutting=player.submit(reply::cut);
        }
    }
    private void start()throws Exception{start(false);}
    private void start(boolean live)throws Exception{
        bind(live);
        track.drain(1);tick();
        check(track.writes==1&&reply.heard()==FIRST&&hw.opened==0,"queued voice counted as audible");
        track.drain(RATE/20-1);tick();
        check(reply.heard()==FIRST&&hw.opened==0,"microphone opened during silence");
        track.drain(119);tick();
        check(reply.heard()==FIRST+119&&reply.queued()>reply.heard(),"playhead offset");
        play(()->reply.start(reply.heard()));
        if(hw.listener.unavailable){idle();return;}
        ready();events("on","listening");
        check(hw.started==1,"microphone did not start");
    }
    private void drain()throws Exception{
        int limit=track.pcm.length/90;
        while(track.heard<track.published&&limit-->0){
            track.drain(193);tick();
            check(cutting==null&&reply.heard()==track.heard,"head lost sync");
        }
        check(track.heard==track.published&&reply.queued()==track.published,"lost tail");
    }
    private void input(int count,boolean voiced)throws Exception{
        samples+=count;
        short[] pcm=new short[count];
        if(voiced)Arrays.fill(pcm,(short)12000);
        SystemClock.advance(count/16);
        hw.reads.add(pcm);
        ready();
        if(hw.closed!=0)idle();
        tick();
    }
    private void feed(int ms,boolean voiced)throws Exception{
        for(int i=0;i<ms&&hw.closed==0;i+=20)input(320,voiced);
    }
    private int onset(int ms)throws Exception{
        start();int at=track.heard;
        input(128,true);input(192,true);feed(ms-20,true);
        check(!track.playing&&track.fifo.isEmpty()&&reply.heard()==at&&reply.queued()==at,"pause did not discard queued PCM");
        return at;
    }
    private void resumed(int at)throws Exception{
        tick();
        check(track.playing&&track.plays==2&&reply.waiting(),"missing silent restart");
        track.drain(RATE/20);tick();
        check(reply.heard()==at&&reply.waiting(),"resumed before audio");
        if(reply.queued()==at)tick(); // The first nonblocking write can return zero.
        check(reply.queued()>at,"resume did not requeue the unheard prefix");
        track.drain(17);tick();
        check(!reply.waiting()&&reply.heard()==at+17,"resumed at wrong breakpoint");
    }
    private float[] pending()throws Exception{
        float[] pcm=hw.voice.submissions.poll(2,TimeUnit.SECONDS);
        check(pcm!=null&&pcm.length>=512,"no local decode");
        boolean signal=false;
        for(float sample:pcm)signal|=sample!=0;
        check(signal,"dropped onset");
        return pcm;
    }
    private void answer(String text)throws Exception{complete(pending(),text);}
    private void complete(float[] pcm,String text)throws Exception{
        // Read only the executor completion counter as a barrier. The real
        // LocalAsr owns its SynchronousQueue, callback and sample erasure.
        Field d=Interruption.class.getDeclaredField("decoder");d.setAccessible(true);
        Field w=AndroidTrial.LocalAsr.class.getDeclaredField("worker");w.setAccessible(true);
        ThreadPoolExecutor jobs=(ThreadPoolExecutor)w.get(d.get(host));
        hw.voice.answers.add(text);
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        submitted++;
        while(jobs.getCompletedTaskCount()<submitted&&System.nanoTime()<end)Thread.sleep(1);
        check(jobs.getCompletedTaskCount()==submitted,"decoder did not finish");
        for(float x:pcm)check(x==0,"decoded samples retained");
    }
    private void completeCut()throws Exception{
        check(cutting!=null,"expected cut");
        for(int i=0;i<100&&!cutting.isDone();i++){
            SystemClock.advance(20);Thread.sleep(1);
        }
        await(cutting);idle();
        check(hw.closed==1&&hw.listener.vad.released&&!track.playing&&track.fifo.isEmpty(),"cut cleanup");
    }
    private void end()throws Exception{
        play(()->{reply.done();reply.done();}); // normal end and Speech.play's finally
        idle();
        check(hw.closed==hw.opened,"microphone leaked");
    }
    @Override public void close()throws Exception{
        host.close();
        SystemClock.advance(16000);
        player.shutdown();capture.shutdown();
        check(player.awaitTermination(3,TimeUnit.SECONDS)&&capture.awaitTermination(3,TimeUnit.SECONDS),"workers stuck");
        Handler.drain();
        check(hw.closed==hw.opened,"unreleased microphone");
        if(hw.listener.loaded.getCount()==0&&!hw.listener.unavailable)
            check(hw.listener.vad.released,"detector leaked");
    }

    private void permissions()throws Exception{
        check(host.bind(owner.id,track,RATE,FIRST)==null,"capture before opt-in");
        hw.granted=false;host.choose(true);
        hw.granted=true;hw.connect(hw.speaker);host.choose(true);
        hw.media.route=Arrays.asList(hw.speaker,hw.wired);host.choose(true);
        hw.connect(hw.wired);host.choose(true);
        events("denied","wired","wired","on");
        check(host.bind(-1,track,RATE,FIRST)==null,"acknowledgement capture");
        volume(0);
        check(host.bind(owner.id,track,RATE,FIRST)==null&&hw.opened==0,"muted capture");
        hw.granted=false;
        SystemClock.advance(751);events("denied","wired","wired","on","denied");
    }
    private void stream()throws Exception{
        start();drain();volume(9);
        track.published+=15927;drain();
        check(track.partial>1&&track.blocked>1,"nonblocking retries untested");
        end();events("on","listening","done");
    }
    private void probeFailure(boolean timeout)throws Exception{
        bind();
        if(timeout){track.sink=null;SystemClock.advance(801);}
        else{track.sink=hw.speaker;track.drain(30);}
        tick();check(cutting!=null,"invalid route not rejected");await(cutting);idle();
        check(hw.opened==0&&track.writes==0,"invalid route exposed voice or mic");
        Handler.drain();
        check(owner.events.contains("wired"),"missing route revocation");
    }
    private void occupied()throws Exception{
        CountDownLatch gate=new CountDownLatch(1);
        capture.submit(()->{gate.await();return null;}); // Manual dictation owns the capture queue.
        try{
            host.choose(true);
            reply=await(player.submit(()->host.bind(owner.id,track,RATE,FIRST)));
            track.published=FIRST+1000;
            track.drain(RATE/20);tick();track.drain(100);tick();
            play(()->reply.start(reply.heard()));
            host.choose(false);
        }finally{gate.countDown();}
        idle();events("on","off");
        check(hw.listener.loaded.getCount()==1&&hw.opened==0,"queued capture survived revocation");
    }
    private void changeOnResume()throws Exception{
        int at=onset(240);
        feed(360,false);answer("好的");feed(440,false);
        int before=track.writes;
        track.sink=hw.speaker;
        track.drain(20);tick();completeCut();Handler.drain();
        check(track.plays==2&&track.writes==before&&track.heard==at&&!owner.events.contains("resumed"),
            "voice escaped a failed restart probe");
    }
    private void shortAck()throws Exception{
        int before=submitted;
        start();
        track.drain(400);tick();
        int at=track.heard;
        feed(240,true);
        feed(360,false);answer("嗯。");tick();
        check(!track.playing&&reply.waiting(),"speculative decoder resumed early");
        feed(440,false);resumed(at);
        drain();end();events("on","listening","held","resumed","done");
        check(owner.heardMs==400000/RATE,"held position included queued samples or the silent route probe");
        check(submitted==before+1&&hw.voice.submissions.isEmpty()&&owner.drafts.isEmpty(),"ack became draft");
    }
    private void overlap()throws Exception{
        start(true);
        track.published=track.pcm.length;
        // Nonblocking writes can block or accept only part of the frame.
        // The advancing playhead must still correspond to the original line.
        for(int i=0;i<12;i++){track.drain(173);input(320,true);}
        check(track.divisor==64&&reply.deciding()&&!reply.waiting(),"onset gain");
        events("on","listening","duck");
        feed(360,false);
        answer("嗯。");
        for(int i=0;i<8;i++){track.drain(173);input(320,false);}
        check(track.divisor==8&&reply.deciding()&&track.flushes==0,"ack gain");
    }
    private void liveAck(boolean more)throws Exception{
        float[] pristine=track.pcm.clone();
        overlap();
        if(more){
            feed(1260,true);
            check(!reply.deciding()&&reply.waiting()&&!track.playing,"slow question did not pause");
            feed(820,false);answer("嗯，我想问刚才谁在说话？");
            tick();completeCut();
            events("on","listening","duck","held","cut","done");
            check(owner.wholeTurn&&owner.drafts.size()==1,"continued question lost");
        }else{
            feed(460,false);
            check(!reply.waiting()&&!reply.deciding(),"ack stuck");
            drain();
            check(track.plays==1&&track.flushes==0&&track.divisor==1,"ack skipped audio");
            end();events("on","listening","duck","unduck","done");
        }
        check(Arrays.equals(pristine,track.pcm),"duck modified the original reply");
    }
    private void liveTail(boolean stop)throws Exception{
        start(true);
        feed(220,true);drain();
        check(reply.deciding()&&reply.heard()==track.published,"dropped overlap at tail");
        String words=stop?"停。":"这是谁？";
        feed(360,false);answer(words);feed(440,false);
        check(reply.deciding(),"unconfirmed cut");
        answer(words);tick();completeCut();
        events("on","listening","duck","held","cut","done");
        check(stop?owner.drafts.isEmpty():owner.drafts.equals(Collections.singletonList(words)),"tail verdict");
    }
    private void liveRevoke(boolean unplug)throws Exception{
        overlap();
        if(unplug){hw.media.remove(hw.wired);Handler.drain();}
        else host.setLiveChat(false);
        tick();completeCut();Handler.drain();
        check(!host.liveChatAllowed()&&owner.drafts.isEmpty()&&!owner.events.contains("unduck"),
                "live speech returned after revocation");
    }
    private void continuation()throws Exception{
        int at=onset(240);
        feed(360,false);answer("不要停。");tick();
        feed(480,false);answer("不要停。");resumed(at);drain();end();
        events("on","listening","held","resumed","done");
        check(owner.drafts.isEmpty(),"negated command stopped playback");
    }
    private void pauseMidQuestion(boolean expired)throws Exception{
        int at=onset(1080);
        feed(800,false);
        float[] first=pending();
        // A pause crossed the endpoint. Did the player actually resume?
        if(expired){SystemClock.advance(700);resumed(at);}
        feed(240,true);
        complete(first,"停。");
        feed(800,true);
        finishQuestion(expired);
    }
    private void finishQuestion(boolean expired)throws Exception{
        feed(840,false);
        float[] second=pending();
        int voiced=0;
        for(float sample:second)if(sample!=0)voiced++;
        String text=expired?"怎么回事？":"刚刚那个人……怎么回事？";
        complete(second,text);tick();completeCut();Handler.drain();
        check(voiced==(expired?1040:2120)*16,"second decode received "+voiced/16+" ms of speech");
        check(owner.wholeTurn,"complete question marked as fragment");
        check(owner.drafts.equals(Collections.singletonList(text)),"duplicate or missing question");
        if(expired)events("on","listening","held","resumed","held","cut","done");
        else events("on","listening","held","cut","done");
    }
    private void verdictDuringVad(String verdict,boolean speech,int delayMs)throws Exception{
        int at=onset(1080);
        feed(800,false);
        float[] first=pending();
        // 1,880 ms leaves 384 samples in the input buffer. The next read
        // completes a 512-sample window while the first decode is in flight.
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        hw.listener.vad.onDecision=()->{
            entered.countDown();
            try{check(release.await(3,TimeUnit.SECONDS),"blocked VAD");}
            catch(InterruptedException e){throw new AssertionError(e);}
        };
        short[] frame=new short[320];
        if(speech)Arrays.fill(frame,(short)12000);
        samples+=frame.length;
        SystemClock.advance(20);
        hw.reads.add(frame);
        try{
            check(entered.await(2,TimeUnit.SECONDS),"missing VAD window");
            complete(first,verdict);
            tick();
            check(cutting==null&&track.plays==1&&reply.waiting(),
                "old verdict won during VAD: cut="+(cutting!=null)+" plays="+track.plays);
            SystemClock.advance(delayMs);
        }finally{
            hw.listener.vad.onDecision=null;
            release.countDown();
        }
        ready();
        if(speech){
            feed(1020,true);
            finishQuestion(false);
        }else if(delayMs==0&&verdict.equals("停。")){
            tick();completeCut();
            events("on","listening","held","cut","done");
            check(owner.drafts.isEmpty(),"stop became a draft");
        }else{
            resumed(at);drain();end();
            events("on","listening","held","resumed","done");
            check(owner.drafts.isEmpty(),"silent window became a draft");
        }
    }
    private void revokePendingEvents()throws Exception{
        onset(1280);feed(800,false);float[] old=pending();
        // The player queued 'held'. Revoke and opt in again before the UI drains.
        host.choose(false);host.choose(true);
        complete(old,"停。");tick();completeCut();Handler.drain();
        check(!owner.events.contains("held")&&!owner.events.contains("done")&&!owner.events.contains("missed"),
            "stale recording state after re-enable "+owner.events);
        check(owner.events.contains("stopped")&&owner.drafts.isEmpty(),"missing interrupted playback receipt");
    }
    private void shortCut(String text,boolean command)throws Exception{
        onset(280);feed(360,false);answer(text);tick();
        check(cutting==null&&!track.playing,"speculative cut");
        feed(480,false);answer(text);tick();completeCut();
        events("on","listening","held","cut","done");
        check(command?owner.drafts.isEmpty():owner.drafts.equals(Collections.singletonList(text)),"short turn verdict");
    }
    private void longTurn(String text,boolean command)throws Exception{
        onset(3400);
        check(cutting!=null&&hw.closed==0,"long speech did not cut while still recording");
        feed(840,false);answer(text);completeCut();
        events("on","listening","held","cut","done");
        check(command?owner.drafts.isEmpty():owner.drafts.equals(Collections.singletonList(text)),"long turn verdict");
    }
    private void reviewOnly(boolean clipped)throws Exception{
        onset(clipped?12300:3400);feed(800,false);
        String text=clipped?"我刚才是想问那个人":"嗯嗯";
        answer(text);completeCut();
        events("on","listening","held","cut","done");
        check(!owner.wholeTurn&&owner.drafts.equals(Collections.singletonList(text)),
            "fragment or backchannel eligible for automatic sending");
    }
    private void failure()throws Exception{
        int at=onset(180);
        input(0,false);resumed(at);drain();end();
        events("on","listening","held","resumed","done");
        check(hw.closed==1&&owner.drafts.isEmpty(),"failed input produced a draft");
    }
    private void slow(boolean longTurn)throws Exception{
        int at=onset(longTurn?3400:1280);
        feed(840,false);float[] old=pending();
        SystemClock.advance(longTurn?2100:700);
        if(longTurn)completeCut();
        else resumed(at);
        complete(old,"换一个话题");tick();
        if(!longTurn)end();
        if(longTurn)events("on","listening","held","cut","missed","done");
        else events("on","listening","held","resumed","done");
        check(owner.drafts.isEmpty(),"late decode reached the UI");
    }
    private void revoke(String how)throws Exception{
        onset(1280);feed(840,false);
        float[] old=pending();Handler.drain();
        switch(how){
            case "unplug":
                hw.media.remove(hw.wired);Handler.drain();hw.connect(hw.wired);
                check(host.bind(owner.id,track,RATE,FIRST)==null,"replug renewed consent");
                break;
            case "background":owner.foreground=false;host.choose(false);break;
            case "permission":hw.granted=false;break;
            case "route":hw.connect(new AudioDeviceInfo(8,AudioDeviceInfo.TYPE_WIRED_HEADSET));break;
            case "mute":volume(0);break;
            default:throw new AssertionError(how);
        }
        SystemClock.advance(100);tick();complete(old,"这是什么");completeCut();Handler.drain();
        check(track.plays==1&&owner.drafts.isEmpty()&&!owner.events.contains("resumed"),"revoked lease resumed or drafted");
    }
    private void queued(String invalidate)throws Exception{
        onset(1280);feed(840,false);Handler.drain();
        answer("我有个问题");tick();completeCut();
        // Delay UI delivery after the worker has already posted its draft.
        if(invalidate.equals("turn"))owner.id++;
        if(invalidate.equals("off"))host.choose(false);
        if(invalidate.equals("mute"))volume(0);
        if(invalidate.equals("restore")){volume(0);volume(55);}
        if(invalidate.equals("denied"))hw.granted=false;
        if(invalidate.equals("unplug"))hw.media.remove(hw.wired);
        if(invalidate.equals("route"))hw.connect(hw.speaker);
        if(invalidate.equals("background"))owner.foreground=false;
        Handler.drain();
        check(owner.drafts.isEmpty(),"queued draft after "+invalidate);
        if(invalidate.equals("route")||invalidate.equals("unplug"))
            check(owner.events.contains("wired"),"missing invalidation on route loss");
    }
    private void cutRevoked()throws Exception{
        onset(3400);feed(840,false);float[] job=pending();
        check(cutting!=null&&!cutting.isDone(),"cut finished before local verdict");
        hw.media.remove(hw.wired);Handler.drain();
        complete(job,"我有个问题");completeCut();Handler.drain();
        check(owner.drafts.isEmpty()&&!owner.events.contains("missed"),"expired turn delivered after unplug");
    }

    private interface Case {void run(HostReplay h)throws Exception;}
    private void soak(int hours)throws Exception{
        Case[] cycle={HostReplay::shortAck,h->h.pauseMidQuestion(false),HostReplay::continuation,
            h->h.shortCut("先停一下。",true),h->h.slow(false),HostReplay::revokePendingEvents,
            h->h.longTurn("我有个问题，刚刚那句什么意思？",false),h->h.pauseMidQuestion(true)};
        int turns=0;
        for(int hour=1;hour<=hours;hour++){
            while(samples<3600L*RATE*hour){
                if(turns>0){
                    owner.id++;owner.events.clear();owner.drafts.clear();
                    hw.opened=hw.started=hw.closed=0;hw.ready.drainPermits();
                    hw.listener.nextReply();track=new Track();cutting=null;
                }
                cycle[turns%cycle.length].run(this);
                turns++;
                Handler.drain();
                check(hw.closed==1&&hw.listener.vad.released,"capture leaked across replies");
                check(hw.ready.availablePermits()<=1&&hw.reads.isEmpty(),"unconsumed input");
                check(!track.playing&&track.fifo.isEmpty(),"stale playback");
                check(hw.voice.submissions.isEmpty()&&hw.voice.answers.isEmpty(),"ASR backlog");
                check(Handler.pending()==1,"expected only the route monitor");
            }
            System.gc();
            Runtime jvm=Runtime.getRuntime();
            System.out.printf("PCM seconds=%d replies=%d decodes=%d heapKiB=%d%n",
                samples/RATE,turns,submitted,(jvm.totalMemory()-jvm.freeMemory())/1024);
        }
    }
    public static void main(String[] args)throws Exception{
        Map<String,Case> tests=new LinkedHashMap<>();
        tests.put("permission-and-route",HostReplay::permissions);
        tests.put("partial-queue-and-volume",HostReplay::stream);
        tests.put("probe-timeout",h->h.probeFailure(true));
        tests.put("wrong-sink",h->h.probeFailure(false));
        tests.put("capture-busy",HostReplay::occupied);
        tests.put("resume-route-change",HostReplay::changeOnResume);
        tests.put("short-ack",HostReplay::shortAck);
        tests.put("live-backchannel",h->h.liveAck(false));
        tests.put("live-ack-then-question",h->h.liveAck(true));
        tests.put("live-tail-question",h->h.liveTail(false));
        tests.put("live-tail-stop",h->h.liveTail(true));
        tests.put("live-switch-off",h->h.liveRevoke(false));
        tests.put("live-unplug",h->h.liveRevoke(true));
        tests.put("negated-stop",HostReplay::continuation);
        tests.put("resume-during-decode",h->h.pauseMidQuestion(false));
        tests.put("fresh-after-expiry",h->h.pauseMidQuestion(true));
        tests.put("vad-during-stop",h->h.verdictDuringVad("停。",true,0));
        tests.put("vad-during-ack",h->h.verdictDuringVad("嗯。",true,0));
        tests.put("vad-quiet-ack",h->h.verdictDuringVad("嗯。",false,0));
        tests.put("vad-quiet-stop",h->h.verdictDuringVad("停。",false,0));
        tests.put("vad-expired-stop",h->h.verdictDuringVad("停。",false,650));
        tests.put("fast-off-on",HostReplay::revokePendingEvents);
        tests.put("explicit-stop",h->h.shortCut("小鲸，先停一下。",true));
        tests.put("short-question",h->h.shortCut("这是什么？",false));
        tests.put("long-turn",h->h.longTurn("我想换个话题，刚才那句再解释一下。",false));
        tests.put("long-stop",h->h.longTurn("请先停一下。",true));
        tests.put("long-ack-draft",h->h.reviewOnly(false));
        tests.put("cutoff-draft",h->h.reviewOnly(true));
        tests.put("quoted-stop",h->h.longTurn("刚才为什么说停一下？",false));
        tests.put("input-failure",HostReplay::failure);
        tests.put("no-detector",h->{h.hw.listener.unavailable=true;h.start();h.drain();h.end();h.events("on");});
        tests.put("short-expiry",h->h.slow(false));
        tests.put("long-expiry",h->h.slow(true));
        tests.put("unplug-after-cut",HostReplay::cutRevoked);
        for(String loss:new String[]{"background","unplug","permission","route","mute"})tests.put(loss,h->h.revoke(loss));
        for(String loss:new String[]{"turn","off","mute","restore","denied","unplug","route","background"})
            tests.put("queued-"+loss,h->h.queued(loss));
        Queue<Throwable> errors=new ConcurrentLinkedQueue<>();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            errors.add(error);error.printStackTrace();
        });
        int repeat=Integer.parseInt(args[0]),failed=0;
        for(int i=0;i<repeat;i++)for(Map.Entry<String,Case> test:tests.entrySet()){
            try(HostReplay h=new HostReplay()){test.getValue().run(h);}
            catch(Exception|AssertionError error){
                failed++;System.err.println("FAIL "+(i+1)+" "+test.getKey());error.printStackTrace();continue;
            }
            if(i==0)System.out.println("PASS "+test.getKey());
        }
        if(!errors.isEmpty())throw new AssertionError("worker failure",errors.peek());
        if(failed>0)throw new AssertionError(failed+" host replays failed");
        System.out.println("PASS "+tests.size()+" cases x "+repeat);
        if(args.length>1)try(HostReplay h=new HostReplay()){h.soak(Integer.parseInt(args[1]));}
        check(Handler.pending()==0&&errors.isEmpty(),"stale callback or worker failure at exit");
    }
}
