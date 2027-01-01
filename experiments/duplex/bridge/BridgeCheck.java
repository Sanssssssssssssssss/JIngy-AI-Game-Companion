package cn.xiaojing.duo;

import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Deterministic timing, stale work and microphone ownership. No native libraries. */
public final class BridgeCheck {
    static final class Track implements PcmBridge.Player {
        int cursor,holds,resumes,flushes;
        int divisor=1;
        boolean overlap;
        public boolean duck(int gain){if(overlap)divisor=gain;return overlap;}
        boolean paused;
        public void pause(){assert !paused;paused=true;holds++;}
        public void resume(){assert paused&&flushes==0;paused=false;resumes++;}
        public void flush(){assert paused;flushes++;}
    }
    private static final class Run {
        long now;
        int submissions,samples;
        boolean busy;
        Runnable duringDetection;
        final Track track=new Track();
        final short[] frame=new short[320];
        float[] lastAudio;
        Consumer<String> pending;
        final PcmBridge bridge;
        Run(){this(PcmBridge.Policy.ORIGINAL);}
        Run(PcmBridge.Policy policy){this(policy,null);}
        Run(PcmBridge.Policy policy,java.util.function.BooleanSupplier music){
            bridge=new PcmBridge(true,true,true,x->{
                if(duringDetection!=null)duringDetection.run();
                return x[0]>.05f;
            },(pcm,done)->{
                submissions++;samples=pcm.length;lastAudio=pcm;
                if(busy)return false;
                pending=done;
                return true;
            },()->now,track,policy,music);
        }
        void feed(int ms,boolean voice){
            Arrays.fill(frame,(short)(voice?5000:0));
            for(int i=0;i<ms/20;i++){
                now+=20;
                if(bridge.accepting())assert bridge.samples(frame,320)||bridge.manualOnly();
                if(bridge.poll()==PcmBridge.Action.PLAY)track.cursor++;
            }
        }
        void shortSound(){
            feed(1100,false);
            assert submissions==0&&track.holds==0;
            feed(200,true);
            assert track.paused&&track.holds==1;
            int held=track.cursor;
            feed(800,false);
            assert (busy?track.cursor>held:track.cursor==held)&&submissions==1&&samples>=16000;
        }
    }
    private static Run waitForReview(){
        Run run=new Run(PcmBridge.Policy.REVIEW);
        run.feed(1100,false);run.feed(1450,true);
        assert run.track.holds==1&&run.track.flushes==0&&run.submissions==0;
        int head=run.track.cursor;
        run.feed(800,false);
        assert head==run.track.cursor&&run.pending!=null;
        return run;
    }
    private static void review(){
        for(String answer:new String[]{"别暂停。","你继续说","我在听","","不用停下来"}){
            Run r=waitForReview();int head=r.track.cursor;
            r.pending.accept(answer);r.feed(60,false);
            assert r.track.cursor==head+3&&r.track.resumes==1&&r.track.flushes==0;
            assert r.bridge.localDraft()==null;
        }
        Run newTurn=waitForReview();
        newTurn.pending.accept("刚才为什么暂停？");
        assert newTurn.bridge.poll()==PcmBridge.Action.CUT;
        assert "刚才为什么暂停？".equals(newTurn.bridge.localDraft());
        Run expired=waitForReview();
        expired.feed(400,false);expired.pending.accept("暂停。");
        assert expired.bridge.poll()==PcmBridge.Action.PLAY&&expired.track.resumes==1;
        Run unplugged=waitForReview();
        unplugged.bridge.close();unplugged.pending.accept("继续");
        assert unplugged.bridge.poll()==PcmBridge.Action.CUT&&unplugged.track.resumes==0;
        // Align to a 512-sample boundary so the very next verdict contains new speech.
        Run racing=waitForReview();
        racing.feed(20,false);
        racing.duringDetection=()->racing.pending.accept("刚才谁在说话");
        racing.feed(80,true);
        assert racing.track.flushes==1&&racing.track.resumes==0&&!racing.bridge.accepting();
        assert "刚才谁在说话".equals(racing.bridge.localDraft());
        Run longTurn=new Run(PcmBridge.Policy.REVIEW);
        longTurn.feed(2200,true);
        assert longTurn.track.flushes==1&&longTurn.submissions==0;
        for(String text:new String[]{"请你接着说吧。","我不是让你接着说！"}){
            Run slow=new Run(PcmBridge.Policy.CONFIRM);
            slow.feed(1100,false);slow.feed(2400,true);slow.feed(800,false);
            assert slow.track.holds==1&&slow.track.flushes==0;
            slow.pending.accept(text);slow.feed(60,false);
            boolean resume=text.startsWith("请");
            assert slow.track.resumes==(resume?1:0)&&slow.track.flushes==(resume?0:1);
            assert resume?slow.bridge.localDraft()==null:text.equals(slow.bridge.localDraft());
        }
    }
    private static void commands(){
        for(String word:new String[]{"暂停。","等等","等一下！","停","别说了","嗯","别停","不要停","听","暂停一下",""}){
            Run r=new Run();r.shortSound();
            r.pending.accept(word);
            r.pending.accept("暂停");
            r.feed(60,false);
            boolean stop=Arrays.asList("暂停。","等等","等一下！","停","别说了").contains(word);
            assert r.track.flushes==(stop?1:0)&&r.track.resumes==(stop?0:1):word;
        }
        Run slow=new Run();slow.shortSound();slow.now+=450;slow.bridge.poll();
        slow.pending.accept("停");
        assert slow.bridge.poll()==PcmBridge.Action.PLAY&&slow.track.resumes==1;
        Run busy=new Run();busy.busy=true;busy.shortSound();
        assert busy.track.resumes==1&&busy.track.flushes==0;
        Run stale=new Run();stale.shortSound();
        stale.bridge.close();stale.pending.accept("嗯");
        assert stale.bridge.poll()==PcmBridge.Action.CUT&&stale.track.resumes==0;
        assert !stale.bridge.samples(stale.frame,320)&&!stale.bridge.packet(new byte[640]);
        Run resumed=new Run();resumed.shortSound();Consumer<String> old=resumed.pending;
        resumed.feed(220,true);old.accept("停");
        assert resumed.bridge.poll()==PcmBridge.Action.HOLD;
        resumed.feed(800,false);resumed.pending.accept("嗯");
        assert resumed.bridge.poll()==PcmBridge.Action.PLAY;
    }
    private static void longSpeech(){
        Run r=new Run();
        r.feed(17000,false);r.feed(1600,true);
        assert r.track.holds==1&&r.track.flushes==1&&r.submissions==0;
        r.feed(900,false);
        assert r.submissions==1&&r.samples>=3*16000&&!r.bridge.accepting();
        assert r.track.resumes==0&&r.track.flushes==1;
        r.pending.accept("合成的玩家草稿");
        assert "合成的玩家草稿".equals(r.bridge.localDraft())&&r.bridge.localDraft()==null;
        Run full=new Run();full.feed(16000,true);
        assert full.submissions==1&&!full.bridge.accepting()&&full.samples<13*16000;
        full.bridge.close();full.pending.accept("迟到");
        assert full.bridge.localDraft()==null;
    }
    private static void stream(){
        for(int key=0;key<7;key++){
            PcmBridge denied=new PcmBridge((key&1)!=0,(key&2)!=0,(key&4)!=0,
                pcm->{throw new AssertionError();},null,()->0,new Track());
            assert !denied.packet(new byte[640])&&!denied.samples(new short[320],320);
            assert denied.poll()==PcmBridge.Action.PLAY;
        }
        int[] seen={0};
        PcmBridge b=new PcmBridge(true,true,true,w->{
            for(float v:w)assert v==(short)(seen[0]++)/32768f:seen[0];
            return false;
        },(pcm,done)->{throw new AssertionError();},()->0,new Track());
        assert !b.packet(new byte[639]);
        int sent=0;
        short[] s=new short[320];
        byte[] raw=new byte[640];
        for(int i=0;i<1500;i++){
            if(i%3==0){
                for(int j=0;j<320;j++,sent++){raw[2*j]=(byte)sent;raw[2*j+1]=(byte)(sent>>8);}
                assert b.packet(raw);Arrays.fill(raw,(byte)0);
            }else{
                for(int count:new int[]{173,147}){
                    for(int j=0;j<count;j++)s[j]=(short)sent++;
                    assert b.samples(s,count);Arrays.fill(s,(short)0);
                }
            }
        }
        assert seen[0]==sent/512*512;
        b.close();
        System.out.printf("PCM frames=1500 samples=%d complete_windows=%d trailing=%d%n",sent,seen[0]/512,sent-seen[0]);
    }
    private static void revokeDuringDetection()throws Exception{
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        Track track=new Track();
        PcmBridge b=new PcmBridge(true,true,true,pcm->{
            entered.countDown();
            try{if(!release.await(2,TimeUnit.SECONDS))throw new AssertionError();}
            catch(InterruptedException e){throw new AssertionError(e);}
            return true;
        },null,()->0,track);
        FutureTask<Boolean> f=new FutureTask<>(()->b.packet(new byte[640])&&b.packet(new byte[640]));
        new Thread(f).start();
        assert entered.await(2,TimeUnit.SECONDS);
        b.close();release.countDown();
        assert !f.get(2,TimeUnit.SECONDS)&&b.poll()==PcmBridge.Action.CUT;
        assert track.flushes==1&&track.resumes==0;
    }
    private static void conversation(){
        for(String words:new String[]{"请暂停","停一下。","先别说了！","等一下","你先停下吧","别播了"}){
            Run r=new Run(PcmBridge.Policy.CONVERSE);
            r.shortSound();r.feed(360,false);r.pending.accept(words);
            assert r.bridge.poll()==PcmBridge.Action.CUT&&r.bridge.localDraft()==null:words;
        }
        for(String words:new String[]{"不要停","别停呀","继续讲吧","嗯嗯","好的","哦","对呀","我还在听呢","请你讲下去","我没让你停","不用听我在听呢","不用挺，我还在听呢。","行呀你继续讲吧"}){
            Run r=new Run(PcmBridge.Policy.CONVERSE);
            r.feed(1420,true);r.feed(800,false);r.pending.accept(words);
            assert r.bridge.poll()==PcmBridge.Action.PLAY&&r.track.flushes==0:words;
        }
        for(String words:new String[]{"换一个。","谁？","我不想看了！","不是这个","怎么停了","那是什么","他是哪个","这人是谁","我有两个问题","别跳了","先看一下"}){
            Run r=new Run(PcmBridge.Policy.CONVERSE);
            r.shortSound();r.pending.accept(words);
            assert r.bridge.poll()==PcmBridge.Action.CUT&&words.equals(r.bridge.localDraft()):words;
        }
        for(String words:new String[]{"听","别停","我说暂停了吗","刚才他喊停一下","没让你停","等车"}){
            Run r=new Run(PcmBridge.Policy.CONVERSE);
            r.shortSound();r.pending.accept(words);
            assert r.bridge.poll()==PcmBridge.Action.PLAY:words;
        }
        for(String words:new String[]{"我没说你接着讲","谁让你继续说","为什么要你继续","不是让你继续说","别再说我在听了"}){
            Run r=new Run(PcmBridge.Policy.CONVERSE);
            r.feed(1400,true);r.feed(800,false);r.pending.accept(words);
            assert r.bridge.poll()==PcmBridge.Action.CUT&&words.equals(r.bridge.localDraft()):words;
        }
        Run expired=new Run(PcmBridge.Policy.CONVERSE);
        expired.shortSound();expired.feed(680,false);expired.pending.accept("暂停");
        assert expired.bridge.poll()==PcmBridge.Action.PLAY;
    }
    private static Run probe(){
        Run r=new Run(PcmBridge.Policy.EARLY_ACK);
        r.feed(1100,false);r.feed(240,true);r.feed(320,false);
        assert r.track.holds==1&&r.submissions==1&&r.track.resumes==0;
        return r;
    }
    private static void liveTiming(){
        Run live=new Run(PcmBridge.Policy.EARLY_ACK),ordinary=new Run(PcmBridge.Policy.EARLY_ACK);
        live.track.overlap=true;
        for(Run r:new Run[]{live,ordinary}){
            r.feed(960,false);r.feed(1280,true);r.feed(560,false);
        }
        assert live.submissions==1&&ordinary.submissions==0;
        ordinary.feed(160,false);
        assert ordinary.submissions==1&&Arrays.equals(live.lastAudio,ordinary.lastAudio);
        live.feed(680,false); // A slow verdict still fits the original wall-clock deadline.
        live.pending.accept("暂停");
        assert live.bridge.poll()==PcmBridge.Action.CUT;
        for(String first:new String[]{"好","报"}){
            // A short "好" can be mistranscribed. Leave enough time for the question either way.
            Run r=new Run(PcmBridge.Policy.EARLY_ACK);
            r.track.overlap=true;
            r.feed(960,false);r.feed(320,true);r.feed(320,false);
            r.pending.accept(first);r.feed(240,false);
            assert r.track.divisor>1&&r.submissions==1;
            r.feed(1280,true);r.feed(560,false);
            assert r.submissions==2&&r.track.resumes==0;
            r.pending.accept("好，我想问下刚才那只猫呢");
            assert r.bridge.poll()==PcmBridge.Action.CUT&&r.bridge.wholeTurn();
        }
    }
    private static void earlyAck(){
        Run stopped=probe();
        stopped.bridge.inputEnded();
        assert stopped.bridge.manualOnly()&&stopped.bridge.poll()==PcmBridge.Action.PLAY;
        stopped.pending.accept("停");
        assert stopped.track.resumes==1&&stopped.track.flushes==0&&!stopped.bridge.stopCommand();
        Run fast=probe();
        fast.pending.accept("嗯。");
        fast.feed(100,false);
        assert fast.track.resumes==0;
        fast.feed(200,false);
        assert fast.track.resumes==0;
        fast.feed(300,false);
        assert fast.track.resumes==1&&fast.submissions==1&&fast.track.flushes==0;
        for(String partial:new String[]{"停","别停","我不想看了","听","","嗯，我有个问题"}){
            Run r=probe();
            r.pending.accept(partial);r.feed(320,false);
            assert r.track.resumes==0&&r.track.flushes==0:partial;
            r.feed(200,false);r.pending.accept("不要停");
            assert r.bridge.poll()==PcmBridge.Action.PLAY&&r.track.flushes==0;
        }
        for(boolean late:new boolean[]{false,true}){
            Run r=probe();
            Consumer<String> old=r.pending;
            if(!late)old.accept("好");
            r.feed(260,false);r.feed(1600,true);
            if(late)old.accept("好");
            r.feed(800,false);
            assert r.track.resumes==0&&r.submissions==2&&r.samples>3*16000;
            r.pending.accept("好，我想换个问题");
            assert r.bridge.poll()==PcmBridge.Action.CUT;
            assert "好，我想换个问题".equals(r.bridge.localDraft());
        }
        Run closed=probe();
        closed.bridge.close();closed.pending.accept("嗯");
        assert closed.bridge.poll()==PcmBridge.Action.CUT&&closed.track.resumes==0;
        Run retry=new Run(PcmBridge.Policy.EARLY_ACK);
        retry.busy=true;retry.feed(240,true);retry.feed(400,false);
        assert retry.track.resumes==0&&retry.submissions==1;
        retry.busy=false;retry.feed(420,false);retry.pending.accept("暂停");
        assert retry.bridge.poll()==PcmBridge.Action.CUT&&retry.bridge.localDraft()==null;
        Run late=probe();
        Consumer<String> old=late.pending;
        late.feed(500,false);old.accept("嗯");
        assert late.bridge.poll()==PcmBridge.Action.HOLD;
        late.pending.accept("先停一下");
        assert late.bridge.poll()==PcmBridge.Action.CUT&&late.bridge.localDraft()==null&&late.bridge.stopCommand();
        Run longTurn=probe();
        longTurn.pending.accept("嗯");longTurn.feed(3600,true);longTurn.feed(800,false);
        assert longTurn.track.resumes==0&&longTurn.track.flushes==1&&longTurn.submissions==2;
        longTurn.now+=1150;longTurn.pending.accept("嗯，我想先问问前面那只戴帽子的猫");
        assert !longTurn.bridge.accepting()&&longTurn.bridge.localDraft()!=null;
    }

    private static Run blockedFinal(){
        Run r=probe();
        // The worker is still decoding the probe at the full 704 ms endpoint.
        r.busy=true;
        for(int i=0;i<30&&r.submissions<2;i++)r.feed(20,false);
        assert r.submissions==2&&r.track.resumes==0&&r.track.flushes==0;
        assert !silent(r.lastAudio);
        return r;
    }
    private static boolean silent(float[] pcm){
        for(float value:pcm)if(value!=0f)return false;
        return true;
    }
    private static void slowDecoder(){
        for(String words:new String[]{"暂停","换一个","不要停"}){
            Run r=blockedFinal();
            Consumer<String> probe=r.pending;
            float[] endpoint=r.lastAudio;
            r.feed(180,false);
            assert r.submissions==2; // No spin while a known probe occupies the worker.
            probe.accept("嗯");
            assert r.submissions==2; // A callback cannot submit to its own worker.
            r.busy=false;
            assert r.bridge.poll()==PcmBridge.Action.HOLD;
            assert r.submissions==3&&r.pending!=probe&&r.lastAudio==endpoint&&!silent(endpoint);
            r.now+=469; // 649 ms since the endpoint, including the wait.
            r.pending.accept(words);
            boolean play=words.equals("不要停");
            assert r.bridge.poll()==(play?PcmBridge.Action.PLAY:PcmBridge.Action.CUT);
            assert words.equals("换一个")?words.equals(r.bridge.localDraft()):r.bridge.localDraft()==null;
        }
        Run expired=blockedFinal();
        expired.feed(200,false);expired.pending.accept("停");expired.busy=false;
        assert expired.bridge.poll()==PcmBridge.Action.HOLD&&expired.submissions==3;
        expired.now+=450;expired.pending.accept("换一个");
        assert expired.bridge.poll()==PcmBridge.Action.PLAY&&expired.bridge.localDraft()==null;
        Run stuck=blockedFinal();
        float[] clip=stuck.lastAudio;
        stuck.pending.accept("停");
        for(int i=1;i<=650;i++){
            stuck.now++;
            assert stuck.bridge.poll()==(i<650?PcmBridge.Action.HOLD:PcmBridge.Action.PLAY);
            assert stuck.lastAudio==clip;
        }
        assert stuck.submissions<=18&&silent(clip)&&stuck.track.flushes==0;
        Run hung=blockedFinal();
        hung.now+=650;hung.pending.accept("停");
        assert silent(hung.lastAudio)&&hung.submissions==2;
        assert hung.bridge.poll()==PcmBridge.Action.PLAY&&hung.track.flushes==0;
        Run closed=blockedFinal();
        closed.bridge.close();closed.busy=false;closed.pending.accept("停");closed.feed(200,false);
        assert silent(closed.lastAudio)&&closed.submissions==2&&closed.track.resumes==0;
        Run revoked=blockedFinal();
        revoked.pending.accept("嗯");revoked.busy=false;revoked.feed(80,false);
        assert revoked.submissions==3;
        revoked.bridge.close();revoked.pending.accept("换一个");
        assert revoked.bridge.localDraft()==null&&revoked.bridge.poll()==PcmBridge.Action.CUT;
        Run newer=blockedFinal();
        float[] stale=newer.lastAudio;
        newer.feed(240,true);
        assert silent(stale)&&newer.track.resumes==0;
        newer.pending.accept("嗯");newer.busy=false;
        newer.feed(320,false);newer.pending.accept("别停");
        newer.feed(500,false);newer.pending.accept("暂停");
        assert newer.bridge.poll()==PcmBridge.Action.CUT&&newer.track.resumes==0;
        // A long turn is already cut. Its late result must not create a draft
        // after expiry or restart playback while the final request waits.
        Run longTurn=probe();
        longTurn.feed(3300,true);longTurn.busy=true;
        for(int i=0;i<45&&longTurn.submissions<2;i++)longTurn.feed(20,false);
        assert longTurn.submissions==2&&!longTurn.bridge.accepting();
        longTurn.now+=100;longTurn.pending.accept("嗯");longTurn.busy=false;
        assert longTurn.bridge.poll()==PcmBridge.Action.CUT&&longTurn.submissions==3;
        longTurn.now+=1900;longTurn.pending.accept("换一个");
        assert longTurn.bridge.localDraft()==null&&longTurn.track.resumes==0;
        Run control=new Run(PcmBridge.Policy.CONVERSE);
        control.busy=true;control.shortSound();
        assert control.submissions==1&&silent(control.lastAudio);
    }
    private static void otherMedia(){
        for(PcmBridge.Policy mode:new PcmBridge.Policy[]{PcmBridge.Policy.CONFIRM,PcmBridge.Policy.EARLY_ACK})
        for(int duration:new int[]{180,3500}){
            Run r=new Run(mode,()->true);
            r.feed(duration,true);r.feed(950,false);
            assert r.bridge.manualOnly()&&!r.bridge.accepting()&&r.submissions==0;
            assert r.track.holds==1&&r.track.resumes==1&&r.track.flushes==0;
            assert r.bridge.localDraft()==null;
            r.bridge.close();assert r.bridge.poll()==PcmBridge.Action.CUT;
        }
        Run slow=new Run(PcmBridge.Policy.EARLY_ACK,()->false);
        slow.feed(3400,true);slow.feed(850,false);
        assert slow.track.flushes==1&&slow.pending!=null;
        slow.now+=310;
        assert slow.bridge.takeCut()==null;
        slow.pending.accept("前面有个问题");
        assert "前面有个问题".equals(slow.bridge.takeCut());
        Run clean=new Run(PcmBridge.Policy.CONFIRM,()->false);
        clean.shortSound();clean.pending.accept("停");
        assert clean.bridge.poll()==PcmBridge.Action.CUT&&!clean.bridge.manualOnly();
        boolean[] active={false};
        Run late=new Run(PcmBridge.Policy.CONFIRM,()->active[0]);
        late.shortSound();
        active[0]=true;late.feed(140,false);
        late.pending.accept("暂停");
        assert late.bridge.manualOnly()&&late.track.resumes==1&&late.track.flushes==0;
        assert late.bridge.localDraft()==null;
        // Force both orderings of the recognizer completing *inside*
        // a media query. Risk wins even over a complete stop command.
        for(boolean music:new boolean[]{true,false}){
            Run[] live=new Run[1];
            boolean[] release={false};
            Run pending=live[0]=new Run(PcmBridge.Policy.CONFIRM,()->{
                if(!release[0])return false;
                live[0].pending.accept("暂停");
                assert live[0].bridge.poll()==PcmBridge.Action.HOLD;
                return music;
            });
            pending.shortSound();release[0]=true;
            for(int tick=0;tick<6&&pending.bridge.accepting();tick++){
                pending.now+=20;
                boolean read=pending.bridge.samples(pending.frame,320);
                PcmBridge.Action state=pending.bridge.poll();
                assert read||!pending.bridge.accepting()&&state==(music?PcmBridge.Action.PLAY:PcmBridge.Action.CUT);
            }
            assert pending.bridge.manualOnly()==music;
            assert music?pending.track.resumes==1&&pending.track.flushes==0:pending.track.flushes==1;
        }
        Run overlap=new Run(PcmBridge.Policy.EARLY_ACK,()->active[0]);
        active[0]=false;overlap.feed(3400,true);
        assert overlap.track.flushes==1&&overlap.bridge.takeCut()==null;
        active[0]=true;overlap.feed(1000,true);
        assert overlap.bridge.manualOnly()&&overlap.bridge.takeCut().isEmpty();
        assert overlap.track.resumes==0&&overlap.submissions==0;
        // An interruption during a binder query still revokes the lease.
        Run[] blocked=new Run[1];
        Run ending=blocked[0]=new Run(PcmBridge.Policy.CONFIRM,()->{blocked[0].bridge.close();return true;});
        ending.feed(200,true);
        for(int i=0;i<15&&ending.bridge.accepting();i++){
            ending.now+=20;ending.bridge.samples(ending.frame,320);ending.bridge.poll();
        }
        assert ending.bridge.poll()==PcmBridge.Action.CUT&&!ending.bridge.manualOnly()&&ending.track.resumes==0;
        System.out.println("PASS overlap, long voice, late playback, own pause and revocation");
    }
    public static void main(String[] args)throws Exception{
        if(!BridgeCheck.class.desiredAssertionStatus())throw new AssertionError("enable assertions");
        otherMedia();stream();commands();review();conversation();earlyAck();liveTiming();slowDecoder();longSpeech();revokeDuringDetection();
        System.out.println("PASS permissions, partial reads, ring wrap, hold, review, confirm, early ACK, bounded ASR retry, cut, resume, timeout, expiry and stale ASR");
    }
}
