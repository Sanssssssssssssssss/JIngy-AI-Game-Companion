package cn.xiaojing.duo;

import static cn.xiaojing.duo.PageHistory.changed;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.JavascriptInterface;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

public final class Companion {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService work=Executors.newFixedThreadPool(2);
    private final MainActivity host;
    private final TurnLog log;
    private TurnLog.Row row;
    private final ExecutorService pins=Executors.newSingleThreadExecutor();
    private String pendingNotice;
    @JavascriptInterface public String diagnostics(){return log.list();}
    @JavascriptInterface public void diagnose(String op,String id,String label){
        main.post(()->{
            if(!host.active()||op==null)return;
            if("start".equals(op)||"stop".equals(op)){
                boolean start="start".equals(op);
                host.getSharedPreferences("review",0).edit().putInt("auto",start?1:0).apply();
                if(start)log.start();else log.stop();
                pins.execute(()->diagnosticNotice(start?"已恢复自动回看。":"已暂停回看，游戏记忆仍会自动更新和压缩。"));
                return;
            }
            if("exportRun".equals(op)){
                if(log.canExport())host.exportPin(TurnLog.ARCHIVE);
                else diagnosticNotice("等最后一轮结束再导出。");
                return;
            }
            if("export".equals(op)){
                if(log.known(id))host.exportPin(id);
                else diagnosticNotice("找不到这条记录。");
                return;
            }
            TurnLog.Snapshot copy="freeze".equals(op)?log.freeze(id,label):null;
            pins.execute(()->{
                try{
                    switch(op){
                        case "beginRun":diagnosticNotice(log.beginRun());break;
                        case "endRun":diagnosticNotice(log.endRun());break;
                        case "clearRuns":diagnosticNotice(log.clearRuns());break;
                        case "preview":
                            JSONObject text=log.preview(id,"saved".equals(label));
                            if(text==null){diagnosticNotice("没找到这轮原文。");break;}
                            String result=text.put("type","diagnostics").put("id",id).toString();
                            main.post(()->host.js("window.whaleReceive?.("+result+")"));
                            break;
                        case "freeze":diagnosticNotice(log.save(copy));break;
                        case "label":diagnosticNotice(log.relabel(id,label));break;
                        case "delete":diagnosticNotice(log.delete(id));break;
                        default:diagnosticNotice("没认出这个操作。");
                    }
                }catch(Exception e){diagnosticNotice("没能写入，请检查存储空间。");}
            });
        });
    }
    void export(String id,Callable<java.io.OutputStream> open){
        pins.execute(()->{
            try(java.io.OutputStream out=open.call()){log.export(id,out);}
            catch(Exception e){diagnosticNotice("没能导出这条记录。");return;}
            diagnosticNotice(TurnLog.ARCHIVE.equals(id)?"已导出长测记录。":"已导出这一条。");
        });
    }
    void diagnosticNotice(String text){
        main.post(()->{pendingNotice=text;resumeDiagnostics();});
    }
    void resumeDiagnostics(){
        if(pendingNotice!=null&&host.active()){
            host.js("window.whaleReceive?.({type:'diagnostics',text:"+JSONObject.quote(pendingNotice)+"})");
            pendingNotice=null;
        }
    }
    private void finish(String stage){
        if(row!=null)row.finish(stage);
        if(onDisplay==null)session.finish(null);
    }
    private void releaseRow(String why){
        if(row!=null){row.interrupted(why);row=null;}
    }
    private void failedName(ReplyTransport net){
        // Only a submitted declaration survives a missing reply. Cancellation,
        // switching sessions, voice drafts and rejected requests take other paths.
        if(net.sent>=0&&(net.status==0||net.status==200)&&!net.pendingName.isEmpty()){
            mind.recordDeclaration(game,net.pendingName);
            net.pendingName="";
        }
    }
    private void failure(ReplyTransport net){
        failedName(net);
        finish(net.status==429?"服务限流":net.retrySeconds>0?"等待限流解除":
            net.status!=0&&net.status!=200?"服务拒绝":net.received>=0?"解析失败":
            net.headers>=0?"读取失败":net.sent>=0?"响应中断":net.phase+"失败");
    }
    private final PocketAgent mind;
    private final AiriSession session;
    @JavascriptInterface public void sessionReady(){session.loaded=true;}
    @JavascriptInterface public void projected(int id,String data){session.projected(id,data);}
    private final Speech speech;
    private volatile int turn;
    // The bridge can revoke permission while a background connection is opening.
    private volatile boolean autoAllowed;
    private boolean waitingForPlayer,quickMic;
    @JavascriptInterface public void ambient(boolean enabled){
        autoAllowed=enabled;
        if(!enabled)main.post(()->{
            if((answering||late!=null)&&!manual)abort();
        });
    }
    private volatile boolean watching;
    private boolean sampling,answering,awaitingFrame,autoEnd;
    private String game="";
    private int[] spoken;
    private PageCadence cadence=new PageCadence();
    private PageHistory pages=PageHistory.EMPTY;
    // A replay is evidence about an earlier page. Never append it as the newest scene.
    private static final class Replay {
        final String text,name;
        final int[] page;
        final long version,at;
        Replay(String text,int[] page,long version,String name){
            this.name=name;
            this.text=text;this.page=page;this.version=version;at=SystemClock.elapsedRealtime();
        }
        boolean matches(int[] key,long window,long now,String name){
            return this.name.equals(name)&&window==version&&now>=at&&now-at<PageHistory.TTL&&PageHistory.sameLine(key,page);
        }
    }
    private Replay replay;
    private static String quote(String text,String speaker){
        return speaker.isEmpty()?text:speaker+"「"+text.replace("「","").replace("」","")+"」";
    }
    private void reviewed(String text,String speaker,int[] page,long version,String name){
        if(watching&&Recorder.revision(host)==version)replay=new Replay(quote(text,speaker),page,version,name);
    }
    // Only requests answered by the exact words of one line can omit the image.
    private static boolean asksSpeaker(String q){
        return q.matches("(?:这一?句(?:话|台词|对白)?是?谁(?:说|讲)的|说话的是谁|谁在说话|这是谁(?:说|讲)的|这句是哪个角色说的)(?:呀|啊|呢|来着)?");
    }
    private static boolean asksWords(String q){
        return q.matches("(?:这一?句(?:话|台词|对白)?是?(?:什么意思|啥意思|怎么理解)"
                +"|(?:这一?句话?)?(?:换你|你)(?:会|想)?(?:怎么|咋)(?:回答|回应|接话|回|接|答)(?:他|她|这句话?)?"
                +"|这一?句话?(?:怎么|咋)(?:回答|回应|接话|回|接|答))(?:呀|啊|呢|嘛)?");
    }
    private static boolean compareImages(String q,boolean compare){
        return (compare || q.matches("(?s).*(?:上一?[页幕帧张]|两[页张幅]|之前|刚才|刚刚|对比|相比|换了|变[了色化成]|多了|少了).*"))
                && q.matches("(?s).*(?:衣|穿|裙|裤|帽|鞋|发型|头发|眼|瞳|脸|表情|动作|姿势|长相|立绘|颜色|形状"
                +"|背景|画面|上屏|屏幕|图[里上]|物[体件品]|东西|道具|手里|桌上|地上|身后|旁边|[左右]边|角落).*");
    }
    // The retry identifies its original view without keeping a third JPEG.
    private int[] retryKey;
    private long retryVersion,retryAt;
    private String retryWindow="";
    // Keep the identity of the game even after the short-lived speech image expires.
    private volatile String windowLabel="";
    private SpeechScene atMic;
    private final Runnable releaseMicScene=()->atMic=null;
    private void dropMicScene(){
        main.removeCallbacks(releaseMicScene);
        atMic=null;
    }
    private void markMicScene(){
        dropMicScene();
        if(!watching&&!party.on()||game.isEmpty())return;
        long now=SystemClock.elapsedRealtime();
        String run=mind.currentRun(game);
        atMic=party.on()?SpeechScene.video(filmFrames,party.opening(now),filmVersion(),now,run)
            :SpeechScene.game(pages,Recorder.revision(host),now,cadence,game,run);
        if(atMic!=null)main.postDelayed(releaseMicScene,Math.max(0,atMic.expiresAt()-SystemClock.elapsedRealtime()));
    }
    private void clearFrames(){
        dropMicScene();
        if(late!=null)abort();
        filmFrames=new WatchFrames();
        windowLabel="";pages=PageHistory.EMPTY;cadence=new PageCadence();spoken=null;retryKey=null;retryWindow="";replay=null;
    }
    private static final long AUTO_GAP=ReplyTransport.AUTO_GAP;
    private long next,attempt,unstableSince,lastComment;
    private int quietFrames,client;
    private boolean manual,frameTurn,companyOnly;
    private final Runnable watchTick=this::observe;
    private ReplyTransport trace;
    private volatile String lastTiming="";
    private Runnable onDisplay;
    private BooleanSupplier watchVoice;
    private int receipt;
    private final GuideThread guideThread=new GuideThread();
    private GuideLinks guideJob;
    private GuideLinks.Result guideSource;
    private void timing(ReplyTransport t,String state){
        t.phase=state;
        lastTiming=t.timing();
    }
    @JavascriptInterface public String lastTiming(){return lastTiming;}
    private static final int OBSERVE_LIMIT=10500, COMMENT_WINDOW=6500;
    // Only an explicit full recap can take the longer path. The player can
    // still interrupt it with another turn, including during an archive read.
    private int deadline;
    // One already submitted frame may finish in the background. It keeps its
    // original turn ID until cancelled. No late reply can reach result().
    private TurnLog.Row late;
    private void endLate(String reason){
        if(late==null)return;
        main.removeCallbacks(expireLate);
        late.screenMemory(reason);
        late.finish("超时");
        late=null;
    }
    private final Runnable expireLate=()->{
        if(late!=null){endLate("late_expired");abort();}
    };
    private boolean sameFrameSource(){
        return trace!=null&&host.active()&&watching&&(manual||autoAllowed)
            &&trace.acceptsFrame(Recorder.revision(host));
    }
    private boolean finishLate(TurnLog.Row event,String title,PocketAgent.Turn value){
        if(late==null)return false;
        if(late!=event)return true;
        boolean kept=value!=null&&game.equals(title)&&sameFrameSource()&&trace.status==200
            &&ReplyTransport.inFrameGrace(trace.elapsed(),deadline)&&mind.archiveLate(title,value);
        if(kept)event.seen(value.excerpt());
        endLate(kept?"late_observation":"late_discarded");
        trace=null;
        return true;
    }
    private final Runnable watchdog=this::onTimeout;
    private void onTimeout(){
        if(!answering)return;
        boolean notify=manual;
        metric(notify?"timeout":"aside_timeout",deadline,frameTurn,false);
        String timeout=trace==null?"超时":trace.phase+"超时";
        if(notify&&trace!=null){
            failedName(trace);
            timing(trace,timeout);
        }
        if(frameTurn&&row!=null&&sameFrameSource()&&trace.elapsed()<ReplyTransport.FRAME_LIMIT_MS){
            late=row;row=null;
            late.mark("超时");
            answering=false;awaitingFrame=false;
            next=SystemClock.elapsedRealtime()+14000;
            endAck();session.finish(null);
            main.postDelayed(expireLate,ReplyTransport.FRAME_LIMIT_MS-trace.elapsed());
        }else{
            if(trace!=null)finish(timeout);
            abort();
        }
        if(notify)send("error","没等到回复，原话留着了。");
    }

    Companion(MainActivity activity){
        host=activity;party=new WatchParty(host);link=new DuoLink(host,this);
        log=new TurnLog(host.getFilesDir(),SystemClock::elapsedRealtime,host.version(),pins,
                host.getSharedPreferences("review",0).getInt("auto",1)!=0);
        pins.execute(log::load);
        session=new AiriSession(code->{
            // Pause hides the WebView before the next posted task can run.
            if(android.os.Looper.myLooper()==main.getLooper())host.js(code);
            else main.post(()->host.js(code));
        });
        mind=new PocketAgent(new AndroidAgentHost(activity),session);
        speech=new Speech(this,activity);
        main.postDelayed(watchTick,900);
    }
    void send(String type,String text){
        if(("draft".equals(type)||"candidate".equals(type)||"preview".equals(type))
                &&atMic!=null&&party.on()&&party.community()&&atMic.audience!=null
                &&party.matches(atMic.audience,false)&&filmVersion()>=0
                &&atMic.resemblesPlayback(text,SystemClock.elapsedRealtime()))send("reviewMic","");
        if("error".equals(type)||"pageChanged".equals(type))endAck();
        if(row!=null)switch(type){
            case "error":finish(row.shown>=0?"声音中断":"出错");break;
            case "quiet":finish("未听清");break;
            case "draft":case "preview":finish("已转写");break;
            case "listening":row.mark("正在听");break;
            case "recognizing":row.mark("识别中");break;
            case "pageChanged":finish("已翻页");break;
        }
        String collecting=late!=null&&"error".equals(type)?",collecting:true":"";
        host.js("window.whaleReceive?.({rid:"+client+",type:"+JSONObject.quote(type)+collecting+",text:"+JSONObject.quote(text)+"})");
    }
    void post(int id,Runnable action){
        main.post(()->{if(current(id)&&host.active())action.run();});
    }
    // A short acknowledgement has no delivery receipt or dialogue entry.
    private volatile int acknowledgement;
    private long lastAck;
    boolean current(int id){return id==turn||id<0&&id==acknowledgement&&~id==turn;}
    @JavascriptInterface public void acknowledge(int request){
        main.post(()->{
            long now=SystemClock.elapsedRealtime();
            if(!host.active()||request!=client||!answering||!manual||guideJob!=null||currentVolume()==0
                ||lastAck!=0&&now-lastAck<60_000)return;
            lastAck=now;
            acknowledgement=~turn;
            if(companyOnly)speech.say(acknowledgement,"嗯，我在。","关心");
            else speech.say(acknowledgement,frameTurn?"让我瞅瞅。":"嗯，我想想。","思考");
        });
    }
    @JavascriptInterface public void stopAck(int request){
        main.post(()->{if(request==client)endAck();});
    }
    private void endAck(){
        if(acknowledgement!=0){acknowledgement=0;speech.stop();}
    }
    void started(String track){
        if(row!=null)row.mark("已起声");
        if(trace!=null&&trace.audio<0){
            trace.audio=trace.elapsed();timing(trace,"已起声");
        }
        host.js("window.whaleReceive?.({rid:"+client+",type:'pcm',track:'"+track+"'})");}
    void mouth(String shape){host.js("window.whaleReceive?.({rid:"+client+",type:'mouth',shape:'"+shape+"'})");}
    // Only delivered subtitles count as something the companion actually said.
    private void result(String value){result(value,null);}
    private void result(String value,Runnable shown){result(value,shown,false);}
    private void result(String value,Runnable shown,boolean reading){result(value,shown,reading,Performance.AUTO);}
    private void result(String value,Runnable shown,boolean reading,Performance act){
        result(value,shown,reading,act,null,0,-1);
    }
    private void result(String value,Runnable shown,boolean reading,Performance act,WatchMoment aside,long start,long version){
        endAck();
        int split=value.indexOf('|');
        if(split<0){send("error","这次没收到回话。");return;}
        TurnLog.Row offered=row;
        if(offered!=null){offered.reply(value.substring(split+1),value.substring(0,split),act);offered.mark("待显示");}
        java.util.concurrent.atomic.AtomicLong visible=aside!=null&&value.length()-split-1<27?
            new java.util.concurrent.atomic.AtomicLong(-1):null;
        onDisplay=()->{
            if(visible!=null)visible.set(SystemClock.elapsedRealtime());
            if(offered!=null)offered.mark("已显示");
            if(shown!=null)shown.run();
            if(offered!=null)offered.folded(mind.folds());
        };
        boolean linked=party.linked();
        watchVoice=aside==null?null:()->autoAllowed&&party.matches(aside,true)
            &&party.clock.voice(aside.generation,start,SystemClock.elapsedRealtime(),
                visible==null?-1:visible.get(),!aside.bullet.isEmpty()?aside.bulletMs:
                    !aside.comment.isEmpty()?aside.commentMs:-1,aside.position)
            &&(!linked||link.fresh())&&(version<0||filmVersion()==version);
        String video=aside==null?"":",watchGeneration:"+aside.generation;
        host.js("window.whaleReceive?.({rid:"+client+",ticket:"+(++receipt)+video+",type:'reply',cue:"+act.cue+",intensity:"+act.intensity+",beats:"+act.beats+",reading:"+reading+",mood:"+JSONObject.quote(value.substring(0,split))
            +",line:"+JSONObject.quote(value.substring(split+1))+"})");
    }
    // A visible subtitle, or completed audio behind a dialog, confirms a line.
    @JavascriptInterface public void displayed(int request,int ticket){delivered(request,ticket,false,false);}
    @JavascriptInterface public void delivered(int request,int ticket,boolean muted,boolean byAudio){
        main.post(()->{
            if(request!=client||ticket!=receipt||onDisplay==null||!host.active())return;
            if(muted)watchVoice=null;
            if(row!=null)row.delivery(muted,byAudio);
            Runnable action=onDisplay;onDisplay=null;action.run();
            if(row!=null)row.confirmed();
        });
    }
    private void forgetPending(){
        onDisplay=null;watchVoice=null;
        if(guideJob!=null){guideJob.cancel();guideJob=null;guideThread.clear();}
        trace=null;
    }
    private void abort(){
        dropMicScene();
        endLate("late_cancelled");
        acknowledgement=0;
        releaseRow("已打断");
        main.removeCallbacks(watchdog);
        // Invalidate first: releasing a pending mute acknowledgement wakes the capture worker.
        turn++;answering=false;
        endListening();forgetPending();host.cancelMic();
        mind.cancel();speech.stop();
        next=SystemClock.elapsedRealtime()+14000;
    }
    @JavascriptInterface public void cut(int request){
        main.post(()->{if(request==client&&row!=null)row.cut();});
    }
    @JavascriptInterface public void cancel(int request){main.post(()->{abort();client=request;});}
    @JavascriptInterface public boolean allowGame(String name){return mind.allowGame(name);}
    @JavascriptInterface public String games(){return mind.games();}
    @JavascriptInterface public String library(){return mind.library();}
    @JavascriptInterface public String sessions(String title){return mind.sessions(title);}
    @JavascriptInterface public void quoteLine(String title,String run,long id,String prefix){
        mind.quoteLine(title,run,id,prefix);
    }
    @JavascriptInterface public String backlog(String title,long before,int limit){
        WatchMoment clip=party.current;
        return mind.dialoguePage(title,null,before,limit,clip,()->!samePage(clip));
    }
    private boolean samePage(WatchMoment clip){
        WatchMoment now=party.current;
        return clip==null?now==null:now!=null&&party.matches(clip,false)
            &&(clip.position<0?now.position<0:now.position>=clip.position);
    }
    private volatile int dialogueRequest;
    @JavascriptInterface public void dialoguePage(String title,String run,long before,int ticket){
        if(title==null||title.length()>96||run==null||!run.matches("[A-Za-z0-9_-]{0,64}")||before<0)return;
        main.post(()->{
            if(!host.active())return;
            int request=++dialogueRequest;
            WatchMoment clip=party.current;
            work.execute(()->{
                String page;
                try{
                    page=mind.dialoguePage(title,run,before,50,clip,
                        ()->request!=dialogueRequest||!samePage(clip));
                }catch(RuntimeException unavailable){page=Backlog.PAGE_ERROR;}
                String prefix="window.whaleReceive?.({type:'dialoguePage',ticket:"+ticket
                    +",game:"+JSONObject.quote(title)+",run:"+JSONObject.quote(run)+",page:";
                String result=prefix+page+"})";
                main.post(()->{
                    if(!host.active()||request!=dialogueRequest)return;
                    boolean valid=samePage(clip)&&(game.isEmpty()||title.equals(game));
                    host.js(valid?result:prefix+Backlog.PAGE_ERROR+"})");
                });
            });
        });
    }
    @JavascriptInterface public void session(String title,String op,String id){
        main.post(()->{
            if(!host.active()||title==null||title.trim().isEmpty()||title.length()>96)return;
            if(!("new".equals(op)||"resume".equals(op)||"delete".equals(op)||"clear".equals(op)))return;
            if(game.equals(title)){
                abort();clearFrames();guideSource=null;guideThread.clear();
                next=attempt=unstableSince=lastComment=0;
            }else stop();
            game=title;
            waitingForPlayer=false;
            boolean changed=mind.session(title,op,id);
            String status="new".equals(op)?"另开了一局。":"resume".equals(op)?"接着上回玩。":
                "delete".equals(op)?"这条记录删掉了。":"这款游戏的记录清空了。";
            host.js("window.whaleReceive?.({type:'session',changed:"+changed+",title:"+JSONObject.quote(title)+",op:"+JSONObject.quote(op)
                +",id:"+JSONObject.quote(id==null?"":id)+",text:"+JSONObject.quote(status)+"})");
        });
    }
    @JavascriptInterface public void notebook(String title){
        main.post(()->{if(host.active()){AndroidAgentHost.editNote(host,mind.book,title);}});
    }
    private static boolean knownVoice(int id){return id==102 || id==104 || id==105 || id==109;}
    @JavascriptInterface public void voice(int id){
        if(!knownVoice(id))return;
        host.getSharedPreferences("voice",0).edit().putInt("speaker",id).apply();
        main.post(()->{if(host.active())speech.warm(id);});
    }
    @JavascriptInterface public void preview(int request){
        main.post(()->{if(host.active() && request==client)speech.preview(turn,currentVoice());});
    }
    @JavascriptInterface public int currentVoice(){
        int id=host.getSharedPreferences("voice",0).getInt("speaker",104);
        return knownVoice(id)?id:104;
    }
    @JavascriptInterface public int currentVolume(){
        return host.getSharedPreferences("voice",0).getInt("volume",55);
    }
    @JavascriptInterface public void volume(int level){
        if(level<0||level>100)return;
        host.getSharedPreferences("voice",0).edit().putInt("volume",level).apply();
        speech.setVolume(level);
    }
    @JavascriptInterface public void setInterruption(boolean chosen){
        main.post(()->{if(!chosen||host.active())speech.setInterruption(chosen);});
    }
    boolean foreground(){return host.foreground();}
    void resetInterruption(){speech.setInterruption(false);}
    void interruption(String event){
        if("cut".equals(event)||"stopped".equals(event)){
            if(row!=null)row.cut();
            if(onDisplay!=null){onDisplay=null;watchVoice=null;session.finish(null);}
        }
        send("interruption",event);
    }
    @JavascriptInterface public void finishMic(){main.post(()->{if(host.active())speech.finish();});}
    @JavascriptInterface public void guide(String title){main.post(()->{
        if(host.active()){abort();guideThread.clear();lookup(title,null);}
    });}
    private void lookup(String title,GuideThread.Turn task){
        int id=turn;
        guideSource=null;
        if(row==null)row=log.begin("攻略","搜索");else row.source("搜索");
        long revision=DeviceKey.revision();
        if(task!=null&&!task.manual)send("guidePlan","");
        guideJob=GuideLinks.show(host,title,task,
            (packet,net)->mind.guide(packet,net,revision,()->current(id)),
            ()->{if(current(id))send("guideOpen","");},()->{
            if(current(id))send("guideSearch","");
        },(answer,plan,details)->{
            if(!current(id)||!host.active())return;
            guideJob=null;
            if(answer!=null&&row!=null)row.reply(answer.line,answer.found?"讲解":"思考");
            finish(answer==null?"已取消":answer.found?"已找到":"未找到");
            if(answer==null){guideThread.clear();send("guideCancel","");return;}
            guideThread.remember(title,plan,details,SystemClock.elapsedRealtime());
            guideSource=answer.url.isEmpty()?null:answer;
            host.js("window.whaleReceive?.({rid:"+client+",type:'guideReply',line:"+JSONObject.quote(answer.line)
                +",via:"+JSONObject.quote(answer.source)+",found:"+answer.found+"})");
        });
    }
    @JavascriptInterface public void openGuide(){main.post(()->{
        if(!host.active()||guideSource==null)return;
        clearFrames();
        GuideLinks.open(host,guideSource);
    });}
    @JavascriptInterface public void pickPsp(int id){main.post(()->host.choosePsp(id));}
    @JavascriptInterface public void cancelPsp(int id){main.post(()->host.dropPsp(id));}
    @JavascriptInterface public void playPsp(int id,String title){main.post(()->host.playPsp(id,title));}
    @JavascriptInterface public void changeGame(String title){main.post(()->{if(host.active())switchGame(title);});}
    private void switchGame(String title){
        if(party.linked())link.skipCurrent();
        party.reset();stop();mind.reset();game=title;
    }
    @JavascriptInterface public void editor(boolean active){
        main.post(()->{if(host.active())host.editOnLowerScreen(active);});
    }
    @JavascriptInterface public void settings(){main.post(()->{if(host.active())DeviceKey.settings(host);});}
    @JavascriptInterface public void mic(boolean auto){openMic(auto,false);}
    @JavascriptInterface public void quickMic(){openMic(true,true);}
    private void openMic(boolean auto,boolean quick){
        main.post(()->{
            if(!host.active())return;
            abort();row=log.begin("语音","本机听写",client);
            autoEnd=auto;quickMic=quick;
            speech.hold(false);host.microphone();
        });
    }
    @JavascriptInterface public void speak(String line,String mood,int request){
        speakTurn(line,mood,request,2,0,"");
    }
    @JavascriptInterface public void speakTurn(String line,String mood,int request,int level,int cut,String tail){
        main.post(()->{
            if(host.active()&&request==client&&line!=null&&line.length()<=240)
                speech.say(turn,line,mood,level,cut,tail);
        });
    }
    @JavascriptInterface public void speakWatch(String line,String mood,int request,int level,int cut,String tail,int ticket){
        main.post(()->{
            if(!host.active()||request!=client||ticket!=receipt||watchVoice==null||line==null||line.length()>240)return;
            BooleanSupplier valid=watchVoice;watchVoice=null;
            int id=turn;
            speech.say(id,line,mood,level,cut,tail,()->{
                if(valid.getAsBoolean())return true;
                post(id,()->{
                    if(ticket!=receipt)return;
                    // A late packet can expire before the WebView's first paint.
                    // Let the subtitle receipt record its own delivery first.
                    Runnable shown=onDisplay;
                    if(shown==null)finish("错过起声时机");
                    else onDisplay=()->{shown.run();finish("错过起声时机");};
                    send("voiceExpired",String.valueOf(ticket));
                });
                return false;
            });
        });
    }
    @JavascriptInterface public void hold(boolean held){main.post(()->speech.hold(held));}
    private volatile CompletableFuture<Long> micPart;
    private Recorder.MicGuard micGuard;
    private void endListening(){
        if(micGuard!=null){micGuard.close();micGuard=null;}
        if(micPart!=null){link.stopListening();micPart=null;}
    }
    void listen(){
        endListening();
        onsetChecked=false;markMicScene();
        micGuard=new Recorder.MicGuard(host,party.linked(),quickMic);
        if(micGuard.mute)micPart=link.startListening();
        if(micGuard.review())send("reviewMic","");
        try{speech.listen(turn,autoEnd,quickMic&&!micGuard.review());}
        catch(RuntimeException failed){endListening();send("error","话筒没能打开。");}
    }
    boolean fastMic(long opened,int firstMs){
        return DuoLink.clearStart(DuoLink.overlapMs(micPart,opened),firstMs);
    }
    private boolean onsetChecked;
    void firstSound(long ready,int firstMs){
        if(onsetChecked)return;
        onsetChecked=true;
        if(party.on()&&ready>0&&firstMs>=0)party.clock.player(SystemClock.elapsedRealtime());
        if(atMic==null)return;
        if(ready<=0||firstMs<0){dropMicScene();return;}
        SpeechScene selected=atMic.atFirstSound(ready+firstMs);
        if(selected!=atMic){
            dropMicScene();atMic=selected;
            if(atMic!=null)main.postDelayed(releaseMicScene,Math.max(0,atMic.expiresAt()-SystemClock.elapsedRealtime()));
        }
    }
    int recorded(int id,long opened,int firstMs,boolean earlyOnly){
        int overlap=DuoLink.overlapMs(micPart,opened);
        boolean uncertain=!DuoLink.clearStart(overlap,firstMs);
        post(id,()->{
            if(!onsetChecked)firstSound(opened,firstMs);
            boolean review=micGuard==null||micGuard.finish();
            micGuard=null;
            boolean tail=micPart!=null&&earlyOnly;
            boolean confirmed=micPart==null||link.stopListening();
            micPart=null;
            if(review||uncertain||!confirmed||tail)send("reviewMic",tail?"tail":"");
        });
        return uncertain&&firstMs>=0&&overlap>0?overlap:0;
    }
    @JavascriptInterface public void ask(String title,String query){askTurn(title,query,false,null,-1);}
    @JavascriptInterface public void retry(String title,String query){askTurn(title,query,true,null,-1);}
    @JavascriptInterface public void askVideo(String title,String query,boolean retry,String item,int generation){
        askTurn(title,query,retry,item==null?"":item,generation);
    }
    @JavascriptInterface public void askSpoken(int from,int request,String title,String query,String item,int generation,boolean later){
        askTurn(title,query,false,item==null||item.isEmpty()?null:item,generation,from,request,later);
    }
    private void askTurn(String title,String query,boolean retry,String item,int generation){
        askTurn(title,query,retry,item,generation,-1,-1,false);
    }
    private void askTurn(String title,String query,boolean retry,String item,int generation,int from,int request,boolean later){
        main.post(()->{
            if(!host.active()||query==null||title==null)return;
            SpeechScene spoken=null;
            if(from>=0){
                if(from!=client||request!=from+1)return;
                // Consume the old ticket before retiring the microphone. All
                // callbacks from the decoder still belong to the old request.
                spoken=atMic;
                abort();client=request;
            }
            if(opening!=null){send("error","先点一下上屏，展开播放控件。");return;}
            // A delayed game request cannot become a video request, or vice versa.
            if((item!=null||party.on())&&!party.acceptsQuestion(title,item,generation)){
                send("pageChanged","播放内容变了，这句先留着。");return;
            }
            if(from<0)abort();
            guideSource=null;
            // Refresh before binding the player's question. A seek can arrive between polling ticks.
            if(party.on()){
                if(party.linked()&&!link.available()){send("error","等上屏同步，原话留着了。");return;}
                syncSharing();
                if(refreshVideo(true))return;
                if(!party.acceptsQuestion(title,item,generation)){
                    send("pageChanged","进度变了，这句先留着。");return;
                }
            }
            // An already active reader can outlive this activity. Bind its first title
            // without tearing down the window or the quote selected after reopening.
            if(spoken!=null){
                boolean video=party.on();
                if(!watching&&!video||!spoken.owns(title,mind.currentRun(title),
                        video?filmVersion():Recorder.revision(host),video?filmFrames:cadence)
                        ||video&&(spoken.audience==null||!party.matches(spoken.audience,false))){
                    send("pageChanged","刚才那一幕换了，这句先留着。");return;
                }
                // A separated second phrase can start well after the tap.
                if(later||!spoken.relevant(query,SystemClock.elapsedRealtime()))spoken=null;
            }
            if(game.isEmpty())game=title;
            else if(!game.equals(title)){if(watching)stop();game=title;mind.reset();}
            row=log.begin(retry?"重试":"提问","本机",from);
            waitingForPlayer=SceneMemory.requestsQuiet(query);
            GuideThread.Turn task=null;
            if(waitingForPlayer||party.on()||PocketAgent.readAloud(query)||PocketAgent.readPrevious(query))
                guideThread.clear();
            else task=guideThread.route(title,query,SystemClock.elapsedRealtime());
            if(task==null||!task.manual)row.question(title,query);
            if(!retry){retryVersion=0;retryKey=null;retryWindow="";}
            if(waitingForPlayer){
                finish("等玩家开口");
                send("quietMode","好，等你叫我。");
                return;
            }
            if(party.on()){
                if(filmVersion()<0&&PocketAgent.wantsCaption(query)){
                    row.source("本机");lastTiming="视频 · 本机";
                    result("倾听|"+(watching?"画面还没连上，我这边读不到字幕。":"我这边没开画面，读不到字幕。"));
                    return;
                }
                videoTurn(query,"",retry,spoken);return;
            }
            if(!watching && (retry&&retryVersion!=0 || PocketAgent.readAloud(query) || PocketAgent.readPrevious(query))){
                finish("未开看屏");send("error","先点「看上屏」，我才能读这句。");return;
            }
            if(task!=null){lookup(title,task);return;}
            String heard=mind.repeatHeard(title,query);
            if(heard!=null){row.source("复述上句");lastTiming="上一句 · 本机";result(heard);return;}
            String note=mind.book.react(title,query);
            if(note!=null){row.source("笔记");result(note);return;}
            run(query,null,false,retry,spoken);
        });
    }
    @JavascriptInterface public int readerState(){return GameReader.state(host);}
    @JavascriptInterface public void readGame(String title){
        main.post(()->{
            if(party.on()||!host.active() || title==null || title.trim().isEmpty() || title.length()>96
                    || Recorder.sharing(host))return;
            if(answering){
                if(manual){send("hint","等我说完这句再开。");return;}
                abort();
            }
            if(!game.equals(title)){game=title;mind.reset();}
            GameProjection.stop(host);
            if(GameReader.start(host)){syncSharing();sampleWindow();}
        });
    }
    @JavascriptInterface public void disableReader(){
        main.post(()->{
            if(!host.active())return;
            GameReader.disable(host);
            syncSharing();
            send("hint","游戏伴读已关闭。");
        });
    }
    @JavascriptInterface public void watch(boolean on,String title){
        main.post(()->{
            if(!host.active())return;
            if(!on){
                if(party.linked()){applyLink(true,false,link.audience());return;}
                if(party.duo()){leaveDuo();return;}
                if(party.on()&&answering){boolean tell=manual;abort();if(tell)send("error","已停止看屏。");}
                endShare();
                if(answering&&frameTurn){boolean tell=manual;abort();if(tell)send("error","已经停止看屏。");}
                return;
            }
            if(!game.equals(title)){game=title;mind.reset();}
            if(GameReader.active())return;
            GameReader.prefer(host,false);
            GameProjection.request(host,42);
        });
    }

    // This answer uses only the player's own words. Neither a presumed screen
    // observation nor a late model reply can enter memory on this path.
    private void offerCompany(int id,String title,String query,ReplyTransport net,TurnLog.Row event,long version){
        if(!current(id)||!host.active()||!answering||!manual||!companyOnly||trace!=net||row!=event||
                !net.awaitingResponse())return;
        if(frameTurn&&(!watching||Recorder.revision(host)!=version))return;
        String line=CompanyReply.choose(query,mind::repeated);
        if(line==null||!net.awaitingResponse())return;
        main.removeCallbacks(watchdog);
        turn++;answering=false;
        mind.cancel();
        event.source(CompanyReply.ROUTE);
        timing(net,CompanyReply.ROUTE);
        metric("ask_local_company",net.elapsed(),frameTurn,false);
        result(line,()->{
            net.shown=net.elapsed();timing(net,CompanyReply.ROUTE);
            mind.remember(title,query,line);event.remembered();
        });
    }

    private void run(String query,GameProjection.Frame seen,boolean aside,boolean retry,SpeechScene voice){
        if(late!=null)abort();
        int id=turn;
        String title=game;
        boolean needsFrame=watching && (aside || retry&&retryVersion!=0 || !PocketAgent.chatOnly(query));
        frameTurn=needsFrame;
        PageHistory saved=pages;
        boolean rewind=needsFrame&&!aside&&PocketAgent.readPrevious(query);
        boolean reading=rewind || (!aside&&needsFrame&&PocketAgent.readAloud(query));
        PageHistory.Page anchored=voice!=null&&needsFrame&&!rewind?voice.page:null;
        Replay heard=needsFrame&&!aside&&!reading&&anchored==null?replay:null;
        boolean guard=retry&&retryVersion!=0;
        int[] originalKey=retryKey;
        long originalAt=retryAt,originalWindow=retryVersion;
        String originalName=retryWindow;
        answering=true;manual=!aside;awaitingFrame=needsFrame&&seen==null;
        final boolean company=!aside&&!reading&&CompanyReply.matches(query);
        companyOnly=company;
        ReplyTransport net=new ReplyTransport(aside,DialogueContext.recap(query),retry);
        net.atOpening=anchored!=null;
        if(!aside&&!reading&&DialogueContext.named(query))net.pendingName=query;
        trace=net;
        if(aside){
            releaseRow("切到观察");
            row=log.begin("旁观","看屏");row.question(title,"");
        }
        final TurnLog.Row event=row;
        event.attach(net,rewind?"读上页":reading?"读本页":needsFrame?"看屏":"对话");
        if(needsFrame)event.mark("取画面");
        main.removeCallbacks(watchdog);
        // A slow observation can still belong in memory. Speech has a shorter window.
        deadline=aside?OBSERVE_LIMIT:net.recap?36000:16000;
        main.postDelayed(watchdog,deadline);
        // The WebView only backs up this watchdog if the bridge goes silent.
        if(!aside)send("waitLimit",Integer.toString(deadline));
        long start=SystemClock.elapsedRealtime();
        work.execute(()->{
            try{
                if(!current(id))return;
                GameProjection.Frame frame=needsFrame&&seen==null&&anchored==null?Recorder.capture(host):seen;
                if(needsFrame&&!aside&&anchored==null&&frame==null&&current(id)&&GameReader.canRetry())
                    frame=Recorder.capture(host);
                String other=anchored==null?mismatch(frame,title):knownTitle(ScreenSource.game(anchored.window),title);
                if(other==null||!other.isEmpty()){post(id,()->suggestGame(other));return;}
                String window=anchored!=null?anchored.window:frame==null||frame.source==null?"":frame.source.window;
                String label=ScreenSource.game(window).gameLabel(null);
                if(!label.isEmpty()&&!windowLabel.isEmpty()&&!label.equals(windowLabel)){
                    post(id,this::changedWindow);return;
                }
                PageHistory history=saved.forWindow(window);
                if(anchored!=null&&!sameGameWindow(anchored)){
                    post(id,()->{answering=false;clearFrames();finish("开口后切换了窗口");
                        send("pageChanged","刚才那一幕换了，这句先留着。");});return;
                }
                byte[] jpg=anchored!=null?anchored.image:Recorder.image(host,frame,needsFrame);
                long version=anchored!=null?anchored.version:frame==null?-1:frame.version;
                if(!current(id))return;
                if(needsFrame && jpg==null){
                    boolean lost=GameReader.active()&&!GameReader.canRetry();
                    post(id,()->{
                        answering=false;
                        finish(lost?"窗口丢失":"取帧失败");
                        if(lost)endShare();
                        if(!aside)send("error",lost?"没看到游戏窗口。切回游戏后再点看上屏。":"刚才那一幕我没看清。");
                    });
                    return;
                }
                int[] sample=anchored!=null?anchored.key:jpg==null?null:signature(jpg);
                long captured=anchored!=null?anchored.at:frame==null?SystemClock.elapsedRealtime():frame.captured;
                if(needsFrame && (sample==null || version<0 || version!=Recorder.revision(host) || !GameReader.stillVisible(version))){
                    post(id,()->{answering=false;finish("画面失效");clearFrames();if(!aside)send("error","刚才没看清，再问一次？");});
                    return;
                }
                if(guard && (!window.equals(originalName)||version!=originalWindow || captured<originalAt || captured-originalAt>=PageHistory.TTL || !PageHistory.sameLine(sample,originalKey))){
                    post(id,()->{
                        answering=false;trace=null;lastTiming="画面已变，未发送";
                        send("pageChanged","已经翻页啦。想问这页，直接发就行。");
                        retryVersion=0;
                    });
                    return;
                }
                PageHistory.Page back=needsFrame&&!aside&&anchored==null?history.previous(sample,version,captured):null;
                PageHistory.Mark[] target={rewind&&back!=null?back.mark:null};
                boolean single=reading&&!rewind&&PocketAgent.lastSentence(query);
                if(needsFrame&&!aside){
                    post(id,()->{
                        if(!watching || Recorder.revision(host)!=version)return;
                        awaitingFrame=false;
                        if(anchored==null){
                            if(!label.isEmpty())windowLabel=label;
                            pages=pages.retain(jpg,sample,version,captured,window);
                        }
                        if(single&&anchored==null)target[0]=pages.mark(jpg);
                        if(anchored==null&&GameReader.active()){
                            cadence.reading(captured);
                            schedule(540);
                        }
                        retryKey=sample;retryWindow=window;retryVersion=version;retryAt=captured;
                    });
                }
                String cached=!single?null:anchored==null?history.cached(sample,version,captured):
                    anchored.freshCaption(SystemClock.elapsedRealtime())?anchored.lastSentence:null;
                if(cached!=null || rewind && (back==null || back.lastSentence!=null)){
                    post(id,()->{
                        answering=false;trace=null;
                        if(version!=Recorder.revision(host)){send("error","游戏窗口换了。");return;}
                        boolean hasText=cached!=null||back!=null;
                        event.source(hasText?"本机原文":"未找到上页");
                        if(hasText)net.projection="字幕直读";
                        if(cached!=null){
                            if(anchored==null)spoken=sample;
                            lastTiming="这句 · 本机 "+net.elapsed()+"ms";
                            result("倾听|"+cached,()->{
                                if(anchored==null)replay=null;
                                mind.reading(title,query,cached,anchored==null?"":anchored.speaker);
                            },true);
                        }else{
                            lastTiming=back==null?"还没有上一页":"上一句 · 本机 "+net.elapsed()+"ms";
                            if(back==null)result("思考|上一句我没赶上。");
                            else result("倾听|"+back.lastSentence,()->{
                                reviewed(back.lastSentence,back.speaker,sample,version,window);
                                mind.reading(title,query,back.lastSentence,back.speaker);
                            },true);
                        }
                    });
                    return;
                }
                String review=heard!=null&&heard.matches(sample,version,captured,window)?heard.text:null;
                PageHistory.Page captionPage=anchored!=null
                        ?(anchored.freshCaption(SystemClock.elapsedRealtime())?anchored:null)
                        :needsFrame&&!aside&&!reading&&review==null?history.currentCaption(sample,version,captured):null;
                String q=captionPage==null?"":query.replaceAll("[\\s，、。？！,.!?]+","").replaceFirst("^(?:小鲸|大肥鱼)","");
                if(captionPage!=null && !captionPage.speaker.isEmpty() && asksSpeaker(q)){
                    post(id,()->{
                        answering=false;trace=null;
                        if(version!=Recorder.revision(host)){send("error","游戏窗口换了。");return;}
                        if(anchored==null)spoken=sample;
                        lastTiming="说话人 · 本机 "+net.elapsed()+"ms";
                        event.source("本机说话人");
                        String answer="讲解|"+captionPage.speaker+"。";
                        result(answer,()->{if(anchored==null)replay=null;mind.remember(title,query,answer);event.remembered();});
                    });
                    return;
                }
                String caption=captionPage!=null&&asksWords(q)?quote(captionPage.lastSentence,captionPage.speaker):null;
                byte[] source=rewind?back.image:caption==null?jpg:null;
                byte[] context=null;
                if(back!=null&&!reading&&caption==null){
                    boolean compare=PocketAgent.compare(query);
                    if(compareImages(query,compare)){
                        // A replay identifies the line, but cannot show what changed around it.
                        review=null;context=back.image;
                    }else if(compare&&review==null){
                        if(back.freshCaption(captured))review=quote(back.lastSentence,back.speaker);
                        else context=back.image;
                    }
                }
                final boolean paired=context!=null;
                if(source!=null&&!paired&&!rewind&&review==null&&!net.recap)net.singleFrame(version);
                if(anchored!=null)event.source("开口画面");
                else if(paired||review!=null||caption!=null)event.source(paired?"前后两图":review!=null?"上页引文":"本页引文");
                event.mark("组织上下文");
                // Start the grace period at upload. Slow setup can cross the original 7.5 s mark.
                if(company)net.afterUpload=()->main.postDelayed(()->{
                    if(!current(id)||!host.active()||!net.awaitingResponse())return;
                    work.execute(()->{
                        if(current(id)&&(!needsFrame||GameReader.stillVisible(version)))
                            post(id,()->offerCompany(id,title,query,net,event,version));
                    });
                },Math.max(2000,CompanyReply.AFTER_MS-net.elapsed()));
                PocketAgent.Turn value=mind.reply(title,rewind?"念一下这句":query,source,context,review,caption,aside,net,
                    ()->current(id)&&(!aside||autoAllowed)&&(!needsFrame||(version>=0&&Recorder.revision(host)==version&&(anchored==null||sameGameWindow(anchored))&&(!net.retrying()||GameReader.stillVisible(version)))));
                if(!current(id))return;
                if(needsFrame && !GameReader.stillVisible(version)){
                    post(id,()->{
                        if(finishLate(event,title,null))return;
                        answering=false;finish("上屏切走");clearFrames();
                        if(!aside)send("error","上屏切走了，回到游戏再问吧。");
                    });
                    return;
                }
                long elapsed=SystemClock.elapsedRealtime()-start;
                // A line can be obsolete even though its screenshot belongs to this session.
                String reaction=aside?SceneMemory.glance(value.seen):"";
                boolean fresh=true;
                if(aside && elapsed<=COMMENT_WINDOW && (!value.spoken.equals("安静")||!reaction.isEmpty())){
                    GameProjection.Frame check=current(id)?(GameReader.active()?GameReader.sample(version):Recorder.capture(host)):null;
                    fresh=check!=null && check.version==version && !changed(sample,signature(check.jpeg));
                }
                final boolean sameScene=fresh;
                final PocketAgent.Turn turnResult=value;
                final String line=turnResult.spoken;
                post(id,()->{
                    if(finishLate(event,title,turnResult))return;
                    answering=false;
                    String mode=aside?"auto":paired?"ask_pair":"ask";
                    if(aside&&value==PocketAgent.SKIP){
                        if(net.sent<0){
                            attempt=0;
                            next=SystemClock.elapsedRealtime()+(net.retrySeconds>0?net.retrySeconds*1000L:9000L);
                        }
                        mode=net.sent<0?"auto_unsent":net.headers<0?"auto_wait":net.status!=200?"auto_http_"+net.status:
                            net.received<0?"auto_read":"auto_parse";
                    }
                    metric(mode,elapsed,jpg!=null,!line.equals("安静"));
                    if(needsFrame && version!=Recorder.revision(host)){
                        finish("窗口变更");if(!aside)send("error","共享窗口变了。");
                        return;
                    }
                    if(turnResult==PocketAgent.SKIP){
                        failure(net);
                        if(!aside)send("error","刚才中断了，原话留着了。");
                        return;
                    }
                    if(aside&&!autoAllowed)return;
                    // A two-image answer can copy text from the old page into "seen".
                    // Keep its confirmed conversation, never promote the mix to a current observation.
                    if(!rewind&&!paired&&anchored==null)mind.observe(title,turnResult,aside);
                    event.seen(turnResult.seen);
                    event.screenMemory(anchored!=null?"opening":rewind?"replay":paired?"comparison":turnResult.seen.isEmpty()?"empty":"observed");
                    if(target[0]!=null)pages=pages.caption(target[0],turnResult.seen,turnResult.speaker);
                    if(!aside){
                        if(needsFrame&&!rewind&&anchored==null)spoken=sample;
                        timing(net,"已收到");
                        result(line,()->{
                            net.shown=net.elapsed();timing(net,net.audio>=0?"已起声":"已显示");
                            if(reading)mind.reading(title,query,turnResult.seen,turnResult.speaker);
                            if(rewind)reviewed(turnResult.seen,turnResult.speaker,sample,version,window);
                            else if(anchored==null)replay=null;
                            if(!reading){
                                mind.remember(title,query,line,paired||anchored!=null?"":turnResult.seen);event.remembered();
                            }
                            metric("context_"+mind.folds()+"_"+turnResult.seen.length(),elapsed,jpg!=null,false);
                        },reading,turnResult.performance);
                    }
                    else {
                        metric("seen_"+turnResult.seen.length(),elapsed,true,false);
                        if(!sameScene||SystemClock.elapsedRealtime()-start>COMMENT_WINDOW){mind.missedRemark(title,turnResult);finish(sameScene?"错过时机":"画面已变");return;}
                        boolean silent=line.equals("安静");
                        boolean glance=!reaction.isEmpty()&&!PocketAgent.quietPage(turnResult.seen);
                        if(silent&&!glance){spoken=sample;finish("主动安静");return;}
                        event.mark("等空闲");
                        host.ambientDelivery(modeNow->{
                            if(!current(id)||row!=event){event.finish("已打断");return;}
                            if(!watching||Recorder.revision(host)!=version||SystemClock.elapsedRealtime()-start>COMMENT_WINDOW){
                                mind.missedRemark(title,turnResult);finish("错过时机");return;
                            }
                            if(!autoAllowed||waitingForPlayer||modeNow==MainActivity.Delivery.BUSY){
                                mind.missedRemark(title,turnResult);finish("避免打扰");return;
                            }
                            if(silent||modeNow==MainActivity.Delivery.REACT){
                                // Only the visible excerpt may trigger a gesture. The unused line stays out of history.
                                mind.missedRemark(title,turnResult);spoken=sample;
                                if(glance)send("glance",reaction);
                                finish(silent?"主动安静":"只做表情");return;
                            }
                            if(mind.repeated(line,turnResult.seen)){mind.missedRemark(title,turnResult);spoken=sample;finish("已说过");return;}
                            if(modeNow==MainActivity.Delivery.TALK){
                                result(line,()->{
                                    if(!watching||Recorder.revision(host)!=version)return;
                                    spoken=sample;lastComment=SystemClock.elapsedRealtime();
                                    mind.remember(title,null,line,turnResult.seen);event.remembered();
                                },false,turnResult.performance);
                            }
                        });
                    }
                });
            }catch(Exception e){
                post(id,()->{
                    if(finishLate(event,title,null))return;
                    answering=false;
                    failure(net);
                    metric(aside?"aside_error":"ask_error",SystemClock.elapsedRealtime()-start,needsFrame,false);
                    if(!aside){
                        timing(net,net.phase+"未完成");
                        send("error",PocketAgent.publicMessage(e));
                    }
                });
            }
        });
    }

    void playbackMetric(int gaps,long lead,long duration){
        if(row!=null){
            TurnLog.Row played=row;
            played.playback(gaps);
            if(onDisplay!=null)main.postDelayed(()->{
                if(row==played&&onDisplay!=null){onDisplay=null;played.finish("播放完成，未确认");session.finish(null);}
            },2500);
        }
        metric("audio_"+gaps+"_"+duration,lead,false,gaps==0);
    }
    // Capture ownership on the main thread before dispatching to speech workers.
    TurnLog.Row speechRow(int id){return id>=0&&id==turn?row:null;}
    void speechMetric(String kind,long start){metric(kind,SystemClock.elapsedRealtime()-start,false,kind.equals("tts"));}
    // Store counts and latency only. No frame, transcript, identifier or game title.
    private void metric(String kind,long ms,boolean frame,boolean spoke){
        android.content.SharedPreferences stats=host.getSharedPreferences("timing",0);
        int n=stats.getInt("total",0);
        stats.edit().putInt("total",n+1).putString("turn"+n%32,kind+","+ms+","+frame+","+spoke).apply();
    }
    private static int[] signature(byte[] jpg){
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inSampleSize=4;
        Bitmap b=BitmapFactory.decodeByteArray(jpg,0,jpg.length,opts);
        if(b==null)return null;
        Bitmap tiny=Bitmap.createScaledBitmap(b,80,48,true);
        int[] p=new int[80*48];
        tiny.getPixels(p,0,80,0,0,80,48);tiny.recycle();if(b!=tiny)b.recycle();
        for(int i=0;i<p.length;i++)p[i]=((p[i]>>16)&255)+2*((p[i]>>8)&255)+(p[i]&255);
        return p;
    }
    private final DuoLink link;
    private boolean checkingDuo,visibleDuo;
    private String opening;
    private long giveUp;
    @JavascriptInterface public int linkOptions(){return link.flags();}
    @JavascriptInterface public void setLink(boolean enabled,boolean frames,boolean audience){
        main.post(()->applyLink(enabled,frames,audience));
    }
    private WatchFrames.PausedPost pendingPost;
    private void applyLink(boolean enabled,boolean frames,boolean audience){
        pendingPost=null;
        if(!host.active())return;
        boolean prior=link.active();
        link.configure(enabled,frames,audience);
        if(!party.linked())return;
        if(!enabled){endLinkedPlayer();return;}
        if(prior!=link.active()||!audience&&party.community()){
            if(answering){boolean notify=manual;abort();if(notify)send("error","分享设置已更新，原话留着了。");}
            clearFrames();
        }
        if(!frames)party.hideSubtitles();
        syncSharing();
        party.audience(audience);party.notifyPage();
    }
    void playback(WatchSnapshot player,long aid,long cid,boolean series,boolean onePart,
                  String[] info,long[] times,String[] lines){
        if(!host.active())return;
        long arrived=SystemClock.elapsedRealtime();
        boolean first=!party.linked();
        WatchFrames.PausedPost resume=pendingPost;
        pendingPost=null;
        boolean window=times!=null&&lines!=null&&times.length>0&&times.length==lines.length;
        WatchMoment before=!first&&window&&party.community()?party.current:null;
        if(first){
            stop();mind.reset();
            host.js("window.whaleReceive?.({type:'duoPlayer',on:false})");
            visibleDuo=false;
        }
        party.link(player,aid,cid,series,link.audience(),onePart,info,times,lines);
        if(first){
            changes.add(TurnLog.WatchChange.LINKED);
            party.sample();game=party.current.title;
            party.notifyPage();schedule(100);
        }else refreshVideo(false);
        syncSharing();
        if(!first&&resume!=null&&party.community()&&link.active()){
            WatchMoment current=party.current;
            filmFrames.ready(arrived,filmVersion());
            if(filmFrames.restorePost(resume,party.lookup(current,"念条评论").apply(current.position),arrived))
                changes.add(TurnLog.WatchChange.POST_RECHECKED);
        }
        if(before!=null&&before.playing&&party.community()&&party.matches(before,true)
                &&autoAllowed&&!answering&&!waitingForPlayer&&!sampling&&guideJob==null&&turn!=advancedTurn&&link.fresh()){
            WatchMoment live=party.current;
            if(party.clock.burstAdvance(SystemClock.elapsedRealtime(),watchDue,before.generation,
                    before.pulse,live.pulse)>0)
                considerVideo(live,filmVersion(),arrived,false,watchDue);
        }
    }
    void suspendLinkedPlayer(){
        if(!party.linked())return;
        changes.add(TurnLog.WatchChange.SUSPENDED);
        pendingPost=party.community()&&watching?filmFrames.suspendPost(SystemClock.elapsedRealtime()):null;
        // A seek can land on the same CID and even the same reported second.
        // Retire that scene without sending the WebView back to the game.
        party.clock.disconnect();
        abort();clearFrames();syncSharing();
        host.js("window.whaleReceive?.({type:'mediaChange',seek:true})");
    }
    void endLinkedPlayer(){endLinkedPlayer(false);}
    void endLinkedPlayer(boolean expired){
        if(!party.linked())return;
        changes.add(expired?TurnLog.WatchChange.TIMEOUT:TurnLog.WatchChange.UNLINKED);
        leaveDuo();
    }
    private void leaveDuo(){
        party.reset();stop();mind.reset();game="";
        host.js("window.whaleReceive?.({type:'duoEnd'})");
        schedule(150);
    }
    // The stock player has no media session. Its visible full-screen controls
    // are an optional clock, never treated as an internal playback event.
    @JavascriptInterface public void joinDuo(String shelf){
        main.post(()->{
            if(!host.active()||!("video".equals(shelf)||"series".equals(shelf))||
                    party.linked()||!visibleDuo||GameReader.state(host)<2)return;
            stop();party.reset();
            if(!GameReader.startBiliDuo(host)){send("hint","先在上屏打开 BiliDuo。");return;}
            opening=shelf;giveUp=SystemClock.elapsedRealtime()+18000;
            schedule(30);
        });
    }
    private void checkDuo(){
        if(checkingDuo||party.linked()||GameReader.state(host)<2)return;
        checkingDuo=true;
        long version=GameReader.version();
        boolean reading=GameReader.biliDuoActive();
        work.execute(()->{
            boolean visible=GameReader.biliDuoVisible();
            String[] controls=reading&&visible?GameReader.biliDuoControls():null;
            WatchSnapshot player=WatchSnapshot.controls(controls,SystemClock.elapsedRealtime());
            boolean surface=player!=null||reading&&visible&&GameReader.biliDuoPlayback();
            main.post(()->{
                checkingDuo=false;
                if(!host.active()||party.linked()||reading!=GameReader.biliDuoActive()||
                        reading&&version!=GameReader.version())return;
                if(visibleDuo!=visible){
                    visibleDuo=visible;
                    host.js("window.whaleReceive?.({type:'duoPlayer',on:"+visible+"})");
                }
                if(!reading)return;
                if(opening!=null){
                    if(player==null){
                        if(!visible||SystemClock.elapsedRealtime()>=giveUp){
                            endShare();send("hint","展开上屏全屏播放控件，再点「看 B 站」。");
                        }
                        return;
                    }
                    party.startDuo(opening,player);opening=null;
                    mind.reset();game=party.current.title;
                    party.notifyPage();syncSharing();
                }else if(party.duo()){
                    if(!surface){leaveDuo();return;}
                    party.controls(player);
                    refreshVideo(false);
                }
            });
        });
    }
    private long filmVersion(){
        if(!watching)return -1;
        if(party.linked())return link.version();
        return GameReader.biliDuoActive()?GameReader.version():GameProjection.version();
    }
    private GameProjection.Frame filmShot(long version,boolean passive,WatchMoment clip,long requested,int id){
        if(version<0||filmVersion()!=version||
                !WatchFrames.timely(clip,party.current,requested,SystemClock.elapsedRealtime()))return null;
        if(party.linked())return link.frame(version,passive,id,clip.playing?-1:clip.position);
        if(GameReader.biliDuoActive())return passive?GameReader.sample(version):GameReader.frame(version);
        return passive?GameProjection.frame(350):GameProjection.frame();
    }
    private final WatchParty party;
    // Since the last video dispatch. The set stores the order of first
    // occurrence, bounded by the enum. Never transfer data across a reset.
    private final java.util.LinkedHashSet<TurnLog.WatchChange> changes=new java.util.LinkedHashSet<>();
    private long priorReader=Long.MIN_VALUE;
    private WatchFrames filmFrames=new WatchFrames();
    @JavascriptInterface public void playerSettings(){main.post(()->{
        if(host.active()&&!WatchListener.openSettings(host))send("hint","请在系统的通知使用权中找到小鲸。");
    });}
    @JavascriptInterface public boolean validMovie(String link){
        return link!=null&&!WatchSnapshot.fromLink(link).mediaId.isEmpty();
    }
    @JavascriptInterface public void joinVideo(String mode,String link,long position,boolean audience){
        main.post(()->{
            if(!host.active()||link==null||link.length()>2048)return;
            if(!party.start(mode,link.trim(),position,audience)){
                send("hint","请填 BV、av、ep 号或完整播放链接。");return;
            }
            stop();mind.reset();game=party.current.title;
            party.notifyPage();
        });
    }
    @JavascriptInterface public void pauseVideoClock(){main.post(()->{
        if(host.active()&&party.on()){
            WatchMoment before=party.current;
            updateVideo(before,party.toggle(),false);
        }
    });}
    @JavascriptInterface public void alignVideo(String shelf,int position,boolean audience){
        main.post(()->{
            if(!host.active())return;
            WatchMoment before=party.current;
            if(party.align(shelf,position,audience))updateVideo(before,true,false);
        });
    }
    @JavascriptInterface public void videoControl(String operation,int value){
        main.post(()->{
            if(!host.active()||!party.on()||operation==null)return;
            WatchMoment before=party.current;
            boolean jumped=false;
            switch(operation){
                case "shift": jumped=party.shift(value);break;
                case "rate": jumped=party.speed(value);break;
                case "public":
                    if(answering&&value==0){boolean tell=manual;abort();if(tell)send("error","已停用弹幕，原话留着了。");}
                    jumped=party.audience(value==1);break;
                default:return;
            }
            updateVideo(before,jumped,false);
        });
    }
    private boolean matchingTitle;
    private long checkedTitle;
    private void checkReturnToGame(){
        long now=SystemClock.elapsedRealtime();
        if(matchingTitle||now-checkedTitle<2400||GameReader.state(host)!=3)return;
        checkedTitle=now;matchingTitle=true;
        int generation=party.current.generation;
        work.execute(()->{
            ScreenSource source=GameReader.foregroundTitle();
            String match=source==null?"":knownTitle(source,"");
            main.post(()->{
                matchingTitle=false;
                WatchMoment m=party.current;
                if(m==null||m.generation!=generation||match==null||match.isEmpty()||!host.active()
                        ||match.equals(WatchMoment.SERIES)||match.equals(WatchMoment.VIDEO))return;
                party.reset();stop();mind.reset();game=match;
                host.js("window.whaleReceive?.({type:'matchedGame',text:"+JSONObject.quote(match)+"})");
            });
        });
    }
    private long resumeDeadline;
    void resumeViewing(){
        resumeDeadline=SystemClock.elapsedRealtime()+2300;
        link.resume();
        if(party.on())schedule(0);
    }
    // A manual request checks the refreshed scene before starting its turn.
    private boolean refreshVideo(boolean asking){
        WatchMoment before=party.current;
        boolean jumped=party.sample();
        return updateVideo(before,jumped,asking);
    }
    private boolean updateVideo(WatchMoment before,boolean jumped,boolean asking){
        WatchMoment current=party.current;
        if(current==null)return true;
        boolean changed=party.sourceChanged()||before!=null&&(!before.key.equals(current.key)||!before.title.equals(current.title));
        if(changed||jumped){
            changes.add(changed?TurnLog.WatchChange.SOURCE:TurnLog.WatchChange.CLOCK);
            dropMicScene();
            filmFrames=new WatchFrames();
            if(changed&&watching&&!party.linked())endShare();
            if(changed||answering||!asking)abort();
            if(changed||!asking)host.js("window.whaleReceive?.({type:'mediaChange',seek:"+!changed+"})");
        }else if(answering&&!manual&&!current.playing)abort();
        if(!game.equals(current.title)){
            mind.reset();game=current.title;
        }
        party.notifyPage();
        return changed;
    }
    private int advancedTurn=-1;
    private void followVideo(){
        if(!party.duo())checkReturnToGame();
        else if(!party.linked()&&!GameReader.biliDuoActive()){leaveDuo();return;}
        refreshVideo(false);
        // The scheduled poll still checks playback, even when its offer was
        // moved forward. A fast local rejection must not request a second frame.
        boolean consumed=advancedTurn==turn;
        advancedTurn=-1;
        if(consumed)return;
        WatchMoment current=party.current;
        long version=filmVersion();
        long requested=SystemClock.elapsedRealtime();
        boolean sample=filmFrames.ready(requested,version)&&!sampling;
        if(answering||waitingForPlayer||guideJob!=null||current==null)return;
        final boolean collect=sample&&current.playing&&current.position>=0;
        if(!collect&&(!autoAllowed||party.cue(version>=0).isEmpty()))return;
        considerVideo(current,version,requested,collect,0);
    }
    private void considerVideo(WatchMoment current,long version,long requested,boolean collect,long scheduled){
        int id=turn;
        host.sampleMode(false,automatic->{
            if(!current(id)||!party.matches(current,true)||answering||waitingForPlayer||guideJob!=null)return;
            // A later player update or the ordinary timer supersedes the early check.
            boolean early=scheduled>0;
            if(early&&(scheduled!=watchDue||SystemClock.elapsedRealtime()>=scheduled||current!=party.current
                    ||!party.linked()||!party.community()||sampling||version!=filmVersion()))return;
            String slot=automatic&&autoAllowed&&(!party.linked()||link.fresh())
                ?party.cue(watching&&filmVersion()>=0):"";
            if(early&&!slot.endsWith("!"))return;
            if(party.glance(slot))send("glance","notice");
            boolean opening=slot.endsWith("~");
            if(!slot.isEmpty()&&mind.canWatch(!opening&&party.current.pulse>0,opening||party.routineScan())){
                // Keep the original tick for playback and cancellation checks.
                // videoTurn claims the turn before returning to the main loop.
                long now=SystemClock.elapsedRealtime();
                if(!early)schedule(WatchClock.POLL);
                else if(now>=scheduled)return;
                videoTurn("",slot,false,null);
                if(early){
                    advancedTurn=turn;
                    metric("burst_advance_"+(now-requested),scheduled-now,false,false);
                }
            }else if(collect&&!sampling&&watching&&version==filmVersion()){
                sampleFilm(current,version,requested);
            }
        });
    }
    // Untimed screenshots keep the original playhead. A stamped one
    // must also fit between the request and the player's new position.
    private static WatchMoment observed(GameProjection.Frame frame,WatchMoment clip,long requested,
            java.util.function.LongFunction<WatchMoment> clock){
        if(frame==null||frame.position<0)return clip;
        WatchMoment sample=clock.apply(frame.position);
        return WatchFrames.timely(clip,sample,requested,frame.captured)?sample:null;
    }
    private void sampleFilm(WatchMoment clip,long version,long requested){
        int id=turn;
        java.util.function.LongFunction<WatchMoment> clock=party.frameClock(clip);
        WatchFrames cache=filmFrames;
        cache.started(requested);
        sampling=true;
        work.execute(()->{
            GameProjection.Frame shot=null;
            int[] pixels=null;
            try{
                if(party.matches(clip,true)&&version==filmVersion()){
                    shot=filmShot(version,true,clip,requested,id);
                    if(shot!=null)pixels=signature(shot.jpeg);
                }
            }catch(RuntimeException unavailable){/* Passive samples never prompt for permission. */}
            GameProjection.Frame frame=shot;
            int[] key=pixels;
            main.post(()->{
                sampling=false;
                if(cache!=filmFrames||!host.active()||!watching||frame==null||!party.matches(clip,true))return;
                if(frame.version!=version||version!=filmVersion()
                        ||!WatchFrames.timely(clip,party.current,requested,SystemClock.elapsedRealtime()))return;
                WatchMoment sample=observed(frame,clip,requested,clock);
                if(sample!=null)cache.retain(frame.jpeg,key,version,
                        frame.position<0?Math.min(requested,frame.captured):frame.captured,sample);
            });
        });
    }
    private void videoTurn(String query,String slot,boolean retry,SpeechScene voice){
        final boolean aside=!slot.isEmpty();
        // Consecutive automatic offers share the WebView request number.
        // Retire any previous native callbacks and undelivered subtitle.
        if(aside){turn++;forgetPending();}
        final int id=turn;
        final long start=SystemClock.elapsedRealtime();
        final long version=filmVersion();
        WatchFrames cache=filmFrames;
        cache.ready(start,version);
        WatchMoment live=cache.subject(party.current,query,aside,version,start);
        WatchQuestion request=live.intent(query,aside);
        boolean picture=version>=0&&request.image;
        PageHistory.Page anchored=picture&&voice!=null?voice.page:null;
        final WatchMoment clip=voice!=null&&request.crowd?voice.audience:
            anchored!=null?voice.video:live;
        java.util.function.LongFunction<WatchMoment> audience=!aside&&request.crowd&&party.community()
                ?party.lookup(clip,query):null;
        PageHistory history=cache.snapshot();
        boolean recall=!aside&&party.community();
        java.util.function.LongFunction<WatchMoment> clock=party.frameClock(clip);
        WatchMoment prior=clip.sceneReply()?clip:request==WatchQuestion.FOLLOW_UP
                ?cache.followScene(clip,query,version,anchored==null?start:anchored.at)
                :version>=0&&request.includeNotes()
            ?cache.context(clip,version,anchored==null?start:anchored.at):clip;
        if(aside){
            releaseRow("切到旁观");row=log.begin("旁观","视频");row.question(clip.title,"");
        }else party.clock.player(start);
        final TurnLog.Row event=row;
        ReplyTransport net=new ReplyTransport(aside,false,retry);
        trace=net;answering=true;manual=!aside;frameTurn=companyOnly=false;
        net.atOpening=anchored!=null;
        net.prime=slot.endsWith("~");
        net.routine=net.prime||aside&&party.routineScan();
        if(priorReader!=Long.MIN_VALUE&&priorReader!=version)changes.add(TurnLog.WatchChange.READER);
        priorReader=version;
        TurnLog.WatchChange[] boundaries=changes.toArray(new TurnLog.WatchChange[0]);
        changes.clear();
        event.attachVideo(net);event.mark("组织上下文");
        if(anchored!=null)event.source("开口画面");
        else if(voice!=null&&clip==voice.audience)event.source("开口弹幕");
        deadline=aside?5300:12000;
        main.removeCallbacks(watchdog);main.postDelayed(watchdog,deadline);
        if(!aside)send("waitLimit",Integer.toString(deadline));
        work.execute(()->{
            try{
                boolean capture=picture&&anchored==null;
                PageHistory.Page shared=capture&&party.linked()?cache.justSampled(clip,version,start):null;
                GameProjection.Frame shot=capture&&shared==null?filmShot(version,false,clip,start,id):null;
                long now=SystemClock.elapsedRealtime();
                WatchMoment observed=observed(shot,clip,start,clock);
                boolean missed=picture&&anchored==null&&(observed==null||!WatchFrames.timely(clip,party.current,start,now));
                int[] key=anchored!=null?anchored.key:shared!=null&&!missed?shared.key:shot!=null&&shot.version==version
                    &&!missed&&now>=shot.captured&&now-shot.captured<1800?signature(shot.jpeg):null;
                byte[] jpg=anchored!=null?anchored.image:shared!=null&&!missed?shared.image:WatchFrames.usable(key)?shot.jpeg:null;
                // The player can explicitly point to an earlier comment. Keep
                // their reference, including the frame frozen at speech onset.
                WatchMoment selected=audience==null?null:audience.apply(clip.position);
                WatchMoment moment=selected!=null?selected:
                        jpg!=null&&anchored==null&&(aside||!request.crowd)?observed:clip;
                WatchMoment context=moment==clip?prior:moment.withNotes(prior.notes);
                WatchMoment evidence=(recall?cache.recall(context,query,start):context).inViewing(cache.openedAt);
                boolean crowd=party.community()&&(aside||request.crowd);
                // Selection is recorded before upload. A missing picture and a
                // picture rejected as stale need different follow-up tests.
                TurnLog.FrameChoice origin=!request.image?TurnLog.FrameChoice.NOT_REQUESTED:
                    !picture?TurnLog.FrameChoice.DISABLED:anchored!=null?TurnLog.FrameChoice.MIC:
                    missed?TurnLog.FrameChoice.LATE:shared!=null?TurnLog.FrameChoice.CACHE:
                    shot==null?TurnLog.FrameChoice.NO_COPY:key==null?TurnLog.FrameChoice.STALE:
                    jpg==null?TurnLog.FrameChoice.UNUSABLE:TurnLog.FrameChoice.LIVE;
                long sampledAt=anchored!=null?anchored.at:shared!=null?shared.at:shot==null?now:shot.captured;
                event.selection(moment.position,evidence.intent(query,aside).name(),
                    aside?(net.prime?"opening":slot.endsWith("!")?"burst":"watch"):voice==null?"text":"voice",
                    crowd?moment.pulse:0,!evidence.reactions.isEmpty(),
                    moment.bulletMs,crowd?moment.bullet:"",moment.supportMs,crowd?moment.support:"",
                    moment.commentMs,crowd?moment.comment:"",crowd?moment.around:"",moment.playing,origin,now-sampledAt,boundaries);
                if(!aside&&picture&&jpg==null&&!missed&&!party.linked()&&GameReader.biliDuoActive()){
                    post(id,()->{answering=false;main.removeCallbacks(watchdog);send("error","请在上屏展开全屏控件，再问一次。");});return;
                }
                if(aside&&(net.prime&&jpg==null||moment.bullet.isEmpty()&&moment.comment.isEmpty()&&!cache.novel(key))){
                    post(id,()->{answering=false;main.removeCallbacks(watchdog);finish("主动安静");});return;
                }
                // A skipped or throttled upload never consumes a visual or
                // audience opportunity. A late result cannot revive it.
                if(aside)net.afterUpload=()->post(id,()->{
                    if(event!=row||!autoAllowed||!party.matches(clip,true))return;
                    party.clock.probe(SystemClock.elapsedRealtime(),slot);
                    if(jpg!=null&&cache==filmFrames)cache.offer(key);
                });
                byte[] previous=jpg==null?null:WatchFrames.previous(history,query,key,version,
                    anchored!=null?anchored.at:shared!=null?shared.at:shot.captured);
                PocketAgent.Turn value=mind.reply(clip.title,query,jpg,previous,null,null,aside,net,
                    ()->current(id)&&party.matches(clip,aside)&&(!aside||autoAllowed&&(!party.linked()||link.fresh()))
                        &&(jpg==null&&evidence.notes.isEmpty()||filmVersion()==version&&GameReader.stillVisible(version)),evidence);
                post(id,()->{
                    if(refreshVideo(false)||!current(id))return;
                    answering=false;main.removeCallbacks(watchdog);
                    if(value==PocketAgent.SKIP||aside&&party.linked()&&!link.fresh()||!party.accepts(clip,aside,start)||
                            (jpg!=null||!evidence.notes.isEmpty())&&filmVersion()!=version){
                        finish("错过时机");if(!aside)send("error","这句没跟上，原话留着了。");return;
                    }
                    if(aside&&cache==filmFrames){
                        if(party.community())cache.noticed(moment,start);
                        if(jpg!=null)cache.remember(moment,value.excerpt(),version,start);
                    }
                    event.seen(moment.stamp());timing(net,"视频");
                    String line=value.spoken;
                    if("安静".equals(line)){finish("主动安静");return;}
                    Runnable show=()->result(line,()->{
                        if(cache==filmFrames)cache.delivered(moment,aside?null:query,start,party.community());
                        // A manually inspected detail is useful on the next cut too.
                        // The observation can span the two shots up to this point.
                        if(!aside&&jpg!=null&&cache==filmFrames&&filmVersion()==version
                                &&request.rememberFrame())
                            cache.remember(moment,value.excerpt(),version,start);
                        if(aside)party.clock.take(SystemClock.elapsedRealtime(),slot);
                        mind.heardWhileWatching(moment,aside?null:query,line,event::savedWhileWatching);
                    },false,value.performance,aside?moment:null,start,jpg!=null||!evidence.notes.isEmpty()?version:-1);
                    if(!aside){show.run();return;}
                    host.ambientDelivery(mode->{
                        if(!current(id)||event!=row||refreshVideo(false)||!current(id))return;
                        if(!autoAllowed||waitingForPlayer||!party.accepts(clip,true,start)||party.linked()&&!link.fresh()||mode==MainActivity.Delivery.BUSY
                                ||(jpg!=null||!evidence.notes.isEmpty())&&version!=filmVersion()){
                            finish("避免打扰");return;
                        }
                        if(mode==MainActivity.Delivery.REACT){
                            party.clock.take(SystemClock.elapsedRealtime(),slot);
                            send("glance",line.substring(0,line.indexOf('|')));finish("只做表情");return;
                        }
                        show.run();
                    });
                });
            }catch(Exception error){
                post(id,()->{answering=false;main.removeCallbacks(watchdog);failure(net);
                    if(!aside)send("error",PocketAgent.publicMessage(error));});
            }
        });
    }

    private long watchDue;
    private void schedule(int interval){
        watchDue=SystemClock.elapsedRealtime()+interval;
        main.removeCallbacks(watchTick);
        main.postDelayed(watchTick,interval);
    }
    private void observe(){
        if(host.isDestroyed())return;
        schedule(PageCadence.IDLE);
        if(!host.active())return;
        link.resume();
        syncSharing();
        if(party.linked()&&!link.available()){
            if(!link.changing()&&SystemClock.elapsedRealtime()>=resumeDeadline)leaveDuo();
            else schedule(400);
            return;
        }
        checkDuo();
        if(opening!=null){
            if(!GameReader.biliDuoActive()||SystemClock.elapsedRealtime()>=giveUp){
                endShare();send("hint","展开上屏全屏播放控件，再点「看 B 站」。");
            }else schedule(400);
            return;
        }
        if(party.on()){
            followVideo();
            boolean attentive=autoAllowed&&!answering&&!waitingForPlayer&&guideJob==null
                    &&(!party.linked()||link.fresh());
            if(party.on())schedule(attentive?party.nextPoll():WatchClock.POLL);
            return;
        }
        sampleWindow();
    }
    boolean sharing(){return party.linked()?link.active():opening==null&&Recorder.sharing(host);}
    private void syncSharing(){
        boolean active=sharing();
        if(active!=watching){
            if(party.on()||!changes.isEmpty())changes.add(active?TurnLog.WatchChange.SHARE_ON:TurnLog.WatchChange.SHARE_OFF);
            watching=active;
            host.js("window.whaleReceive?.({type:'watch',on:"+active+",switching:"+link.changing()+"})");
            clearFrames();quietFrames=0;attempt=unstableSince=lastComment=0;
            next=active?SystemClock.elapsedRealtime()+6000:0;
            if(!active&&answering&&(frameTurn||party.on())){
                boolean notify=manual;
                abort();
                if(notify)send("error","这次共享结束了。");
            }
        }
    }
    // Give the initial manual shot priority. Upload latency must not stall the reader.
    private boolean canSample(boolean duo){
        return watching && !sampling && guideJob==null && (!answering || duo && !awaitingFrame);
    }
    // Match only metadata from the allowed foreground window against known games.
    // Never submit a frame from a positively identified different title to this session.
    private static boolean sameGameWindow(PageHistory.Page page){
        if(!GameReader.active())return true; // Projection has its own revision check.
        ScreenSource visible=GameReader.foregroundTitle();
        return visible!=null&&visible.window.equals(page.window);
    }
    private String mismatch(GameProjection.Frame frame,String selected){
        return frame==null?"":knownTitle(frame.source,selected);
    }
    private String knownTitle(ScreenSource source,String selected){
        return mind.matchGame(source,selected);
    }
    private void changedWindow(){
        stop();
        send("chooseGame","上屏换游戏啦，点左上角选一下这局。");
    }
    private void suggestGame(String title){
        if(title==null){
            // A normalized title can correspond to two different save histories.
            stop();send("chooseGame","有两条同名记录，点左上角选一下这局。");return;
        }
        // ScreenSource matches a unique, known foreground title only.
        if(!party.on()&&GameReader.active()&&(!answering||!manual)&&!title.equals(WatchMoment.SERIES)&&!title.equals(WatchMoment.VIDEO)){
            abort();clearFrames();mind.reset();game=title;waitingForPlayer=false;
            host.js("window.whaleReceive?.({type:'matchedGame',text:"+JSONObject.quote(title)+"})");return;
        }
        stop();send("suggestGame",title);
    }
    private void sampleWindow(){
        long revision=watching?Recorder.revision(host):-1;
        if(late!=null&&!sameFrameSource())abort();
        if(revision<0){if(watching)clearFrames();return;}
        pages=pages.expire(revision,SystemClock.elapsedRealtime());
        boolean duo=GameReader.active();
        if(!canSample(duo))return;
        int id=turn;
        PageCadence session=cadence;
        host.sampleMode(duo,observable->{
            if(!current(id)||session!=cadence||!canSample(duo)||revision!=Recorder.revision(host))return;
            sampling=true;
            boolean candidate=observable&&autoAllowed&&!waitingForPlayer&&!answering;
            work.execute(()->{
                GameProjection.Frame shot=null;
                int[] pixels=null;
                try{
                    if(current(id) && revision==Recorder.revision(host)){
                        shot=duo?GameReader.sample(revision):Recorder.capture(host);
                        if(shot!=null)pixels=signature(shot.jpeg);
                    }
                }catch(RuntimeException unavailable){/* release the sampler even if decoding failed */}
                final GameProjection.Frame frame=shot;
                final int[] key=pixels;
                main.post(()->{
                    sampling=false;
                    if(!current(id)||session!=cadence||!watching||!host.active()||guideJob!=null)return;
                    String other=mismatch(frame,game);
                    if(other==null||!other.isEmpty()){suggestGame(other);return;}
                    if(key==null){
                        boolean lost=revision!=Recorder.revision(host);
                        // A transient screenshot failure is distinct from a missing window.
                        if(duo&&!lost){quietFrames=0;return;}
                        if(lost)clearFrames();
                        if(answering&&frameTurn)return;
                        if(++quietFrames>=2 && GameReader.active()){
                            endShare();
                            send("hint","游戏收起来了，我先不看啦。");
                        }else if(quietFrames==3)send("hint","还没看到画面，请确认共享的是游戏窗口。");
                        return;
                    }
                    if(frame.version!=revision||revision!=Recorder.revision(host))return;
                    String label=frame.source==null?"":frame.source.gameLabel(null);
                    if(!label.isEmpty()){
                        if(!windowLabel.isEmpty()&&!windowLabel.equals(label)){changedWindow();return;}
                        windowLabel=label;
                    }
                    if(cadence.first()&&candidate)send("hint","嗯，能看见游戏了。");
                    quietFrames=0;
                    boolean stable=cadence.inspect(key,frame.captured,duo);
                    schedule(cadence.delay());
                    if(stable){
                        pages=pages.retain(frame.jpeg,key,revision,frame.captured,frame.source==null?"":frame.source.window);
                        if(replay!=null && frame.captured>=replay.at && !replay.matches(key,revision,frame.captured,frame.source==null?"":frame.source.window))replay=null;
                    }
                    if(!candidate||answering){unstableSince=0;return;}
                    long now=SystemClock.elapsedRealtime();
                    if(now<next||(attempt!=0&&now-attempt<AUTO_GAP)||(lastComment!=0&&now-lastComment<27_000)||!changed(key,spoken)){unstableSince=0;return;}
                    if(unstableSince==0)unstableSince=now;
                    if(!stable&&now-unstableSince<5400)return;
                    host.ifObservable(()->{
                        long at=SystemClock.elapsedRealtime();
                        if(!current(id)||answering||!watching||guideJob!=null||revision!=Recorder.revision(host)
                                ||!autoAllowed||waitingForPlayer||at<next||(attempt!=0&&at-attempt<AUTO_GAP)||at-frame.captured>1800)return;
                        attempt=at;unstableSince=0;
                        run("",frame,true,false,null);
                    });
                });
            });
        });
    }
    private void endShare(){
        opening=null;
        GameReader.stop();GameProjection.stop(host);
        watching=false;clearFrames();
        host.js("window.whaleReceive?.({type:'watch',on:false})");
    }
    void stop(){pendingPost=null;speech.setInterruption(false);endShare();abort();waitingForPlayer=false;guideSource=null;guideThread.clear();}
    void pause(boolean requestingMic){
        pendingPost=null;
        speech.setInterruption(false);
        dropMicScene();
        turn++;answering=false;
        endListening();link.pause();
        if(!requestingMic)releaseRow("退到后台");
        clearFrames();
        main.removeCallbacks(watchdog);forgetPending();mind.cancel();speech.stop();
        send("paused",requestingMic?"permission":"");
    }
    void leave(){stop();link.pause();party.reset();mind.reset();}
    void close(){
        main.removeCallbacksAndMessages(null);leave();party.close();pins.shutdown();work.shutdownNow();speech.close();
    }
}
