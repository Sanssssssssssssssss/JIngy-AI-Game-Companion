package cn.xiaojing.duo;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;

/** A foreground subscription. No polling, notification access, or shared login. */
final class DuoLink extends BroadcastReceiver {
    static final String PEER="cn.xfangfang.biliduo.jingy";
    private static final String ACTION="cn.xiaojing.duo.WATCH_PLAYBACK";
    private static final String CONTROL="cn.xiaojing.duo.WATCH_SUBSCRIBE";
    private final MainActivity host;
    private final Companion companion;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private boolean registered;
    private long stamp,eventNanos,skipped,renewed;
    private volatile long subscription;
    private volatile long playingUntil;
    private volatile boolean changing;
    boolean available(){return connected&&!changing;}
    boolean changing(){return changing;}
    // Only a report from the actual player can extend this window. Polling
    // the projected playhead on the lower screen is not a heartbeat.
    boolean fresh(){return available()&&SystemClock.elapsedRealtime()<playingUntil;}
    // Main thread only. The video app mutes its own player, never the shared media stream.
    private long listeningCid,listeningSince,lastQuiet,quietUntil;
    // Earliest sound eligible for automatic sending in the player's monotonic clock. Zero means unconfirmed.
    // The mixer can still emit the preceding syllable after the player accepted volume = 0.
    private static final long SPEAKER_TAIL_MS=160;
    private CompletableFuture<Long> quiet;
    // Playback ticks can stall during a seek or buffering. Renew the 3.5 s
    // mute lease independently, only while this capture owns the same player.
    private final Runnable renewMic=new Runnable(){
        public void run(){
            if(quiet==null||!registered||!connected||listeningCid!=cid||subscription==0)return;
            signal();
            main.postDelayed(this,1000);
        }
    };
    CompletableFuture<Long> startListening(){
        stopListening();
        if(!available()||cid<=0||subscription==0)return CompletableFuture.completedFuture(0L);
        CompletableFuture<Long> result=quiet=new CompletableFuture<>();
        listeningCid=cid;listeningSince=SystemClock.elapsedRealtimeNanos();
        renewMic.run();
        return result;
    }
    // Mute acknowledgement alone cannot rule out a syllable already queued
    // in the speaker. Never wait for it or trim the beginning of the question.
    // Zero means clear, -1 means unconfirmed. Positive values describe
    // the part of this recording that could still contain player audio.
    static int overlapMs(CompletableFuture<Long> lease,long opened){
        if(lease==null)return 0;
        if(lease.isCompletedExceptionally())return -1;
        long ready=lease.getNow(0L);
        if(ready<=0||opened<=0||ready-opened>1000)return -1;
        return (int)Math.max(0,ready-opened);
    }
    static boolean clearStart(int overlap,int firstMs){
        return overlap==0 || overlap>0 && firstMs>=overlap;
    }
    boolean stopListening(){
        if(quiet==null)return false;
        long now=SystemClock.elapsedRealtime();
        boolean confirmed=lastQuiet!=0&&now-lastQuiet<3500&&now<quietUntil;
        clearListening();
        if(registered&&subscription!=0)signal();
        return confirmed;
    }
    private void clearListening(){
        main.removeCallbacks(renewMic);
        CompletableFuture<Long> old=quiet;
        quiet=null;quietUntil=lastQuiet=listeningSince=listeningCid=0;
        if(old!=null)old.complete(0L);
    }
    void skipCurrent(){
        skipped=cid;
        disconnect();
        // Stay registered for the next source's empty availability notice.
        // Do not renew the title, clock or frame channel for a dismissed part.
        revoke();
    }
    private volatile long cid;
    private volatile long pausedAt=-1;
    private volatile int senderUid=-1;
    private volatile Messenger reader;
    private volatile long revision=1L<<57;
    private volatile boolean images,connected;

    DuoLink(MainActivity host,Companion companion){
        this.host=host;this.companion=companion;
        prefs=host.getSharedPreferences("videoLink",Context.MODE_PRIVATE);
        images=prefs.getBoolean("images",false);
    }
    boolean supported(){return Build.VERSION.SDK_INT>=34;}
    boolean enabled(){return supported()&&prefs.getBoolean("enabled",false);}
    boolean audience(){return prefs.getBoolean("audience",false);}
    int flags(){return supported()?(enabled()?1:0)|(images?2:0)|(audience()?4:0):-1;}
    boolean active(){return available()&&images&&reader!=null;}
    long version(){return active()?revision:-1;}
    void configure(boolean enable,boolean frames,boolean discussion){
        if(!supported())return;
        prefs.edit().putBoolean("enabled",enable).putBoolean("images",frames)
            .putBoolean("audience",discussion).apply();
        skipped=0;
        if(images!=frames){images=frames;reader=null;revision++;}
        if(!enable)pause();
        else if(registered)subscribe();
        else resume();
    }
    void resume(){
        if(!registered&&enabled()&&host.active()){
            host.registerReceiver(this,new IntentFilter(ACTION),Context.RECEIVER_EXPORTED);
            registered=true;
            subscribe();
        }
    }
    // Outside capture, only player events can renew an existing grant.
    private void subscribe(){
        subscription=SystemClock.elapsedRealtimeNanos();
        signal();
    }
    private void revoke(){
        if(subscription==0)return;
        subscription=0;
        signal();
    }
    private void signal(){
        if(!supported())return;
        long now=SystemClock.elapsedRealtimeNanos();
        renewed=now;
        Intent request=new Intent(CONTROL).setPackage(PEER)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY|Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("listening",subscription!=0&&quiet!=null)
                .putExtra("listeningCid",listeningCid).putExtra("listeningSince",listeningSince)
                .putExtra("issued",now).putExtra("subscription",subscription)
                .putExtra("images",subscription!=0&&images)
                .putExtra("audience",subscription!=0&&audience());
        try{
            host.sendBroadcast(request,null,BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true).toBundle());
        }catch(RuntimeException unavailable){/* a missing lease expires on the player */}
    }
    void pause(){
        if(registered){
            registered=false;
            host.unregisterReceiver(this);
            revoke();
        }
        disconnect();
    }
    private void disconnect(){
        main.removeCallbacks(timeout);
        clearListening();
        connected=false;changing=false;playingUntil=0;pausedAt=-1;senderUid=-1;reader=null;cid=0;revision++;
    }
    private final Runnable timeout=()->finish(true);
    private void finish(){finish(false);}
    private void finish(boolean expired){
        if(!connected)return;
        disconnect();
        companion.endLinkedPlayer(expired);
    }
    @Override public void onReceive(Context context,Intent source){
        if(!registered||!enabled()||!host.active()||!ACTION.equals(source.getAction())
                ||Build.VERSION.SDK_INT<34||!PEER.equals(getSentFromPackage()))return;
        try{
            if(source.getBooleanExtra("ready",false)){
                if(subscription==0)subscribe();else signal();
                return;
            }
            if(subscription==0||source.getLongExtra("subscription",0)!=subscription)return;
            long t=source.getLongExtra("stamp",0),age=SystemClock.elapsedRealtime()-t;
            // The last old frame, detach and next first frame can share a
            // millisecond. Older players have no finer ordering information.
            long order=source.getLongExtra("eventNanos",0);
            if(t<stamp||age<0||age>3000||t==stamp&&order>0&&order<=eventNanos)return;
            long part=source.getLongExtra("cid",0);
            if(source.getBooleanExtra("changing",false)){
                if(!connected||part!=cid||changing)return;
                stamp=t;eventNanos=order;changing=true;playingUntil=0;reader=null;revision++;
                // Keep the subscription and the original disconnect deadline.
                // Only the next rendered frame can restore the channel.
                stopListening();
                companion.suspendLinkedPlayer();
                return;
            }
            if(source.getBooleanExtra("ended",false)){
                if(part==0||part==skipped)skipped=0;
                if(part==0||part==cid){stamp=t;eventNanos=order;finish();}
                return;
            }
            if(part>0&&part==skipped){revoke();return;}
            long aid=source.getLongExtra("aid",0);
            WatchSnapshot player=WatchSnapshot.linked(source.getStringExtra("title"),source.getStringExtra("bvid"),
                    aid,source.getLongExtra("ep",0),source.getIntExtra("part",0),source.getLongExtra("position",-1),
                    source.getLongExtra("duration",-1),source.getBooleanExtra("playing",false),
                    source.getFloatExtra("speed",1f),t);
            if(player==null||part<=0)return;
            if(quiet!=null){
                if(part!=listeningCid)clearListening();
                else if(source.getLongExtra("listeningSince",0)==listeningSince){
                    long until=source.getLongExtra("quietUntil",0);
                    if(source.getBooleanExtra("micQuiet",false)&&age<1600&&until>SystemClock.elapsedRealtime()
                            &&(lastQuiet==0||t<quietUntil&&t-lastQuiet<3500)){
                        lastQuiet=t;quietUntil=until;
                        quiet.complete(player.playing?t+SPEAKER_TAIL_MS:t);
                    }else stopListening();
                }
            }
            if(quiet==null&&SystemClock.elapsedRealtimeNanos()-renewed>=1_500_000_000L)signal();
            skipped=0;
            Messenger next=images?source.getParcelableExtra("reader",Messenger.class):null;
            int uid=getSentFromUid();
            if(!connected||part!=cid||uid!=senderUid||!java.util.Objects.equals(reader,next))revision++;
            senderUid=uid;pausedAt=player.playing?-1:player.positionMs;
            stamp=t;eventNanos=order;cid=part;reader=next;
            long remaining=player.durationMs<=0||!player.playing?2500:
                    (long)Math.ceil((player.durationMs-player.positionMs)/(double)player.speed);
            playingUntil=player.playing?t+Math.min(2500,remaining):0;
            changing=false;connected=true;
            main.removeCallbacks(timeout);main.postDelayed(timeout,4200-age);
            boolean shared=audience();
            String[] info=shared?source.getStringArrayExtra("watchInfo"):null;
            if(!images&&info!=null&&info.length==4)info[3]="";
            companion.playback(player,aid,part,source.getBooleanExtra("series",false)||player.mediaId.startsWith("ep"),
                    shared&&source.getBooleanExtra("onePart",false),info,
                    shared?source.getLongArrayExtra("dmMs"):null,shared?source.getStringArrayExtra("dmWords"):null);
        }catch(BadParcelableException|ClassCastException bad){finish();}
    }
    private final java.util.concurrent.atomic.AtomicInteger ticket=new java.util.concurrent.atomic.AtomicInteger();
    // Called on the same worker pool as MediaProjection. Each reply has a
    // one-shot address and is checked against the current consent and part.
    private static GameProjection.Frame decode(Bundle data,long version,long sent){
        byte[] image=data.getByteArray("jpeg");
        if(image==null||image.length<4||image.length>=200000||image[0]!=-1||image[1]!=-40)return null;
        // Older players didn't send a playhead. A partial or impossible
        // timestamp, on the other hand, must not silently borrow another frame.
        if(!data.containsKey("frameStampMs")&&!data.containsKey("framePositionMs"))
            return new GameProjection.Frame(image,version);
        long stamp=data.getLong("frameStampMs",-1),ms=data.getLong("framePositionMs",-1);
        if(stamp<sent||stamp>SystemClock.elapsedRealtime()||ms<0||ms>359999000L)return null;
        return new GameProjection.Frame(image,version,stamp,ms);
    }
    GameProjection.Frame frame(long expected,boolean passive,int turn,long pause){
        if(Looper.myLooper()==Looper.getMainLooper())return null;
        long token=subscription,wanted=cid,deadline=SystemClock.elapsedRealtime()+(passive?480:1250);
        Messenger channel=reader;
        int uid=senderUid;
        if(token==0||expected<0||channel==null)return null;
        boolean allow=!passive&&uid>=0&&pause>=0&&pause==pausedAt;
        long permit=0;
        try{
            for(;;){
                if(token!=subscription||wanted!=cid||version()!=expected||!companion.current(turn)
                        ||permit!=0&&pause!=pausedAt)return null;
                int id=ticket.incrementAndGet();
                CompletableFuture<Bundle> response=new CompletableFuture<>();
                Message ask=Message.obtain(null,1,id,0);
                ask.getData().putLong("cid",wanted);
                ask.getData().putLong("subscription",token);
                if(allow)ask.getData().putLong("pausedPositionMs",pause);
                if(permit!=0)ask.getData().putLong("pausePermit",permit);
                ask.replyTo=new Messenger(new Handler(Looper.getMainLooper(),reply->{
                    response.complete(reply.what==1&&reply.arg1==id&&(uid<0||reply.sendingUid==uid)
                            ?reply.getData():null);
                    return true;
                }));
                long sent=SystemClock.elapsedRealtime();
                if(sent>=deadline)return null;
                Bundle data;
                try{
                    channel.send(ask);
                    data=response.get(Math.max(0,deadline-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
                }finally{response.cancel(false);}
                long now=SystemClock.elapsedRealtime();
                if(now>=deadline||data==null||data.getLong("cid")!=wanted||token!=subscription
                        ||wanted!=cid||version()!=expected||!companion.current(turn))return null;
                if(!data.containsKey("pausePermit")){
                    GameProjection.Frame frame=decode(data,expected,sent);
                    if(permit!=0&&(pause!=pausedAt||frame==null||frame.position!=pause))return null;
                    return frame;
                }
                // A blank JPEG alone never authorizes a retry. The player
                // issues a single grant only for a busy or buffering surface.
                byte[] empty=data.getByteArray("jpeg");
                long after=data.getLong("retryAtMs",-1);
                if(!allow||permit!=0||pause!=pausedAt||empty==null||empty.length!=0
                        ||data.containsKey("frameStampMs")||data.containsKey("framePositionMs")
                        ||after<=sent||after-now>500||after>=deadline)return null;
                permit=data.getLong("pausePermit",0);
                if(permit<=0)return null;
                if(after>now)Thread.sleep(after-now);
            }
        }catch(InterruptedException stop){Thread.currentThread().interrupt();}
        catch(ExecutionException|TimeoutException|RemoteException|BadParcelableException|ClassCastException ignored){}
        return null;
    }
}
