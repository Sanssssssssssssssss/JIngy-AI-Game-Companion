package cn.xiaojing.duo;

import java.util.function.Consumer;

/** Virtual time, silent PCM and synthetic clip IDs. One replay per utterance. */
public final class FrameReplay {
    static final int START=3200;
    static final String WHO="这是谁";
    static final VisionReplay.Tape TAPE=new VisionReplay.Tape("cut",true,VisionReplay.Change.CUT,0,0);
    enum Event { NORMAL, PAUSE, SEEK, SWITCH, REVOKE, BLANK, GAP, CANCEL, MEDIA }
    record Turn(int hold,int cut,int finish,String text) {}

    // The bridge owns endpointing, early acknowledgement, timeout and post-CUT collection.
    static final class Voice implements PcmBridge.Decoder {
        int now,window,due,lag;
        Consumer<String> pending;
        final int delay;
        Voice(int delay){this.delay=delay;}
        public boolean submit(float[] data,Consumer<String> result){
            if(pending!=null)return false;
            pending=result;
            due=now+delay;
            return true;
        }
        Turn play(int duration,String words,Event event){
            int hold=-1,cut=-1;
            short[] silence=new short[PcmBridge.FRAME];
            BridgeCheck.Track track=new BridgeCheck.Track();
            try(PcmBridge bridge=new PcmBridge(true,true,true,
                    pcm->(++window*32>=START+64+lag && window*32<=START+duration),
                    this,()->now,track,PcmBridge.Policy.EARLY_ACK,()->event==Event.MEDIA)){
                for(now=20;now<=START+15000;now+=20){
                    if(bridge.accepting())bridge.samples(silence,silence.length);
                    if(pending!=null && now>=due){
                        Consumer<String> done=pending;
                        pending=null;
                        if(event==Event.CANCEL)bridge.close();
                        done.accept(words);
                    }
                    PcmBridge.Action action=bridge.poll();
                    if(action==PcmBridge.Action.HOLD && hold<0)hold=now;
                    if(action==PcmBridge.Action.PLAY && hold>=0)return new Turn(hold,-1,now,"");
                    if(action==PcmBridge.Action.CUT){
                        if(cut<0)cut=now;
                        String draft=bridge.takeCut();
                        if(draft!=null)return new Turn(hold,cut,now,draft);
                    }
                }
                throw new AssertionError("no endpoint");
            }
        }
    }

    // Recheck ownership after transcription. A pause may survive, a new visit may not.
    static int select(SpeechScene scene,Turn turn,WatchFrames frames,WatchClock clock,long version){
        if(scene==null||scene.page==null||scene.video==null||turn.text.isEmpty()
                ||!scene.owns(WatchMoment.VIDEO,"run",version,frames)
                ||!clock.sameScene(scene.video.generation)||!scene.relevant(turn.text,turn.finish))return 0;
        return scene.page.image[0];
    }

    record Pair(int draft,int hold,int guarded) {}
    static Pair replay(Turn turn,int age,int change,Event event){
        WatchClock clock=new WatchClock();
        WatchFrames frames=new WatchFrames();
        SpeechScene held=null;
        long version=1;
        int next=START-age;
        int eventAt=START+400;
        for(int now=0;now<=turn.finish;now+=10){
            if(now!=next&&now!=eventAt&&now!=turn.hold&&now!=turn.finish)continue;
            boolean after=now>=eventAt;
            String item=after&&event==Event.SWITCH?"B":"A";
            boolean paused=after&&event==Event.PAUSE;
            long position=30000+(paused?eventAt:now)-(after&&event==Event.SEEK?10000:0);
            if(clock.update(item,now,position,!paused,1f))frames=new WatchFrames();
            if(after&&event==Event.REVOKE)version=-1;
            WatchMoment live=new WatchMoment(false,"demo",item,position,!paused,clock.generation,"","");
            if(now==next){
                next+=VisionReplay.POLL;
                if(frames.ready(now,version)&&!paused&&!(event==Event.GAP&&now>=START-1600)){
                    int id=now<START+change?1:2;
                    frames.started(now);
                    frames.retain(new byte[]{(byte)id},event==Event.BLANK?new int[3840]:TAPE.pixels(now,id),
                        version,now,live);
                }
            }
            if(now==turn.hold)held=SpeechScene.video(frames,live,version,now,"run");
            if(now==turn.finish){
                if(held==null)throw new AssertionError("no HOLD");
                SpeechScene latest=SpeechScene.video(frames,live,version,now,"run");
                // Backdate the two positive VAD windows, including the 20 ms poll rounding.
                int first=turn.hold/32*32-64;
                return new Pair(select(latest,turn,frames,clock,version),
                    select(held,turn,frames,clock,version),
                    select(held.atFirstSound(first),turn,frames,clock,version));
            }
        }
        throw new AssertionError("missing draft tick");
    }

    static final class Score {
        int hit,wrong,missing;
        void add(int id,int expected){
            if(id==0)missing++;
            else if(id==expected)hit++;
            else wrong++;
        }
        int count(){return hit+wrong+missing;}
        public String toString(){return hit+"/"+wrong+"/"+missing;}
    }
    static void sweep(int duration){
        Turn turn=new Voice(180).play(duration,WHO,Event.NORMAL);
        VisionReplay.require(WHO.equals(turn.text)&&turn.cut>=turn.hold
                &&(duration<3000?turn.cut==turn.finish:turn.cut<turn.finish),"bridge timing");
        System.out.printf("voice=%d hold=%d cut=%d draft=%d ms%n",
            duration,turn.hold-START,turn.cut-START,turn.finish-START);
        for(int change:new int[]{-400,40,450,2100}){
            Score draft=new Score(),hold=new Score(),guarded=new Score();
            for(int age=0;age<2550;age+=50){
                Pair pair=replay(turn,age,change,Event.NORMAL);
                int expected=change<=0?2:1;
                draft.add(pair.draft,expected);
                hold.add(pair.hold,expected);
                guarded.add(pair.guarded,expected);
            }
            System.out.printf("scene_change=%+d draft=%s hold=%s guarded=%s%n",change,draft,hold,guarded);
        }
    }
    // Keep only references already produced by the sampler. No VAD
    // callback can ask for a frame from the future or force a new read.
    static final class Ring {
        private final SpeechScene[] refs=new SpeechScene[3];
        private int next;
        void offer(SpeechScene ref){refs[next++%refs.length]=ref;}
        SpeechScene before(long when){
            for(int i=1;i<=Math.min(next,refs.length);i++){
                SpeechScene scene=refs[(next-i)%refs.length];
                if(scene!=null&&scene.page!=null&&scene.nearSpeech(when))return scene;
            }
            return null;
        }
    }

    static void cadence(int period,int lag,boolean margin){
        Voice voice=new Voice(180);
        voice.lag=lag;
        Turn turn=voice.play(640,WHO,Event.NORMAL);
        int estimate=turn.hold/32*32-64-(margin?96:0);
        Score early=new Score(),late=new Score(),paired=new Score(),fresh=new Score();
        for(int change:new int[]{-400,-120,-40,40,120,400}){
            for(int phase=0;phase<period;phase+=10){
                WatchFrames frames=new WatchFrames();
                WatchClock clock=new WatchClock();
                Ring ring=new Ring();
                for(int t=START-phase-period;t<=turn.hold;t+=period){
                    if(t<0)continue;
                    clock.update("A",t,30000+t,true,1f);
                    WatchMoment clip=new WatchMoment(false,"demo","A",30000+t,true,clock.generation,"","");
                    int id=t<START+change?1:2;
                    // Synthetic forced cadence, independent of the release's
                    // adaptive interval. Still use normal retention and expiry.
                    frames.ready(t,1);
                    frames.retain(new byte[]{(byte)id},TAPE.pixels(t,id),1,t,clip);
                    ring.offer(SpeechScene.video(frames,clip,1,t,"run"));
                }
                SpeechScene scene=ring.before(estimate);
                // One extra local read at HOLD, before the transcript. If
                // both sides of the onset disagree, abstain. Do not use the
                // synthetic clip ID for anything except generating and grading.
                int t=turn.hold,expected=change<0?2:1;
                clock.update("A",t,30000+t,true,1f);
                WatchMoment clip=new WatchMoment(false,"demo","A",30000+t,true,clock.generation,"","");
                int shot=t<START+change?1:2;
                int[] key=TAPE.pixels(t,shot);
                frames.retain(new byte[]{(byte)shot},key,1,t,clip);
                SpeechScene current=SpeechScene.video(frames,clip,1,t,"run");
                int id=select(scene,turn,frames,clock,1);
                fresh.add(select(current,turn,frames,clock,1),expected);
                boolean match=scene!=null&&current.page!=null&&PageHistory.sameLine(scene.page.key,current.page.key);
                paired.add(match?id:0,expected);
                (change<0?early:late).add(id,change<0?2:1);
            }
        }
        VisionReplay.require(early.count()+late.count()==fresh.count()&&fresh.count()==paired.count(),"paired trials");
        if(margin||lag==0)VisionReplay.require(paired.wrong==0&&paired.hit>0,"agreement inside detection budget");
        VisionReplay.require(paired.hit<=early.hit+late.hit&&paired.missing>=early.missing+late.missing,"no invented frame");
        System.out.printf("period=%d lag=%d margin=%s prior=%s later=%s hold_read=%s agree=%s%n",
            period,lag,margin,early,late,fresh,paired);
    }
    public static void main(String[] args){
        sweep(640);
        sweep(3840);
        Voice late=new Voice(180);
        late.lag=96;
        Turn delayed=late.play(640,WHO,Event.NORMAL);
        Score stress=new Score();
        for(int age=0;age<2550;age+=50)stress.add(replay(delayed,age,40,Event.NORMAL).guarded,1);
        System.out.println("detection_lag=+96 scene_change=+40 guarded="+stress);

        Turn shortAsk=new Voice(180).play(640,WHO,Event.NORMAL);
        for(Event event:new Event[]{Event.PAUSE,Event.SEEK,Event.SWITCH,Event.REVOKE,Event.BLANK,Event.GAP}){
            Pair result=replay(shortAsk,200,450,event);
            int expected=event==Event.PAUSE?1:0;
            VisionReplay.require(result.hold==expected&&result.guarded==expected,event.name());
        }
        for(String words:new String[]{"嗯","暂停","现在这是谁","为什么"}){
            Turn turn=new Voice(180).play(words.equals("嗯")?640:1280,words,Event.NORMAL);
            if(words.equals("嗯"))VisionReplay.require(turn.cut<0,"ack resumed");
            else if(words.equals("暂停"))VisionReplay.require(turn.cut>0&&turn.text.isEmpty(),"stop");
            else VisionReplay.require(turn.text.equals(words),"question must reach selector");
            VisionReplay.require(replay(turn,200,450,Event.NORMAL).guarded==(turn.text.isEmpty()?0:1),words);
        }
        // After a long CUT the decoder has two seconds to supply the text.
        Turn slow=new Voice(660).play(3840,WHO,Event.NORMAL);
        VisionReplay.require(WHO.equals(slow.text)&&slow.cut>0,"long decode after CUT");
        for(Event event:new Event[]{Event.CANCEL,Event.MEDIA,Event.NORMAL}){
            Turn turn=new Voice(event==Event.NORMAL?2020:180).play(3840,WHO,event);
            VisionReplay.require((event==Event.MEDIA?turn.cut<0:turn.cut>0)&&turn.text.isEmpty()&&replay(turn,200,450,event).guarded==0,event.name());
        }
        Turn expired=new Voice(180).play(11520,WHO,Event.NORMAL);
        VisionReplay.require(WHO.equals(expired.text)&&replay(expired,200,450,Event.NORMAL).guarded==0,"expiry");
        System.out.println("15 controls passed");
        for(int period:new int[]{2550,850,320,160}){
            cadence(period,0,false);
            cadence(period,0,true);
            cadence(period,96,false);
            cadence(period,96,true);
        }
    }
}
