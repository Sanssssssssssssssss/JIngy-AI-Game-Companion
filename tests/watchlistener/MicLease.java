package cn.xiaojing.duo;

import android.content.*;
import android.os.*;
import java.util.concurrent.CompletableFuture;
import static android.os.Handler.advance;
import static android.os.SystemClock.now;

/** Synthetic player. No playback ticks after connection, only replies to control broadcasts. */
public class MicLease extends MainActivity {
    final DuoLink link=new DuoLink(this,new Companion());
    Intent request;
    boolean reply=true;
    int mutes;
    long expires;

    MicLease(){
        link.resume();
        playback(1,request);
        assert link.available();
    }
    static boolean listening(Intent control){return control.getBooleanExtra("listening",false);}
    void sendBroadcast(Intent control,String permission,Bundle options){
        request=control;
        if(!listening(control))return;
        mutes++;
        assert control.getLongExtra("listeningCid",0)==1;
        if(reply)new Handler(null).postDelayed(()->playback(1,control),20);
    }
    void playback(long cid,Intent control){
        long id=control.getLongExtra("listeningSince",0);
        if(listening(control))expires=now+3500;
        link.onReceive(this,new Intent("cn.xiaojing.duo.WATCH_PLAYBACK")
                .putExtra("subscription",control.getLongExtra("subscription",0))
                .putExtra("stamp",now).putExtra("aid",7L).putExtra("cid",cid)
                .putExtra("position",1000L).putExtra("playing",true)
                .putExtra("listeningSince",id).putExtra("micQuiet",listening(control))
                .putExtra("quietUntil",expires));
    }
    void noRenewals(){
        int before=mutes;
        advance(5000);
        assert before==mutes : "mute renewed after release";
        assert !link.stopListening();
        link.pause();
    }
    void longHold(){
        CompletableFuture<?> first=link.startListening();
        advance(20);
        long firstAck=now;
        assert first.isDone();
        for(int ms=0;ms<8000;ms+=20){
            advance(20);
            assert now<expires : "speaker unmuted after "+(now-firstAck)+" ms without playback ticks";
        }
        assert link.stopListening() && !listening(request);
        assert (Long)first.join()>=firstAck+150 : "automatic send inside speaker tail";
        noRenewals();
    }
    void overlap(){
        long opened=now;
        CompletableFuture<Long> lease=link.startListening();
        assert DuoLink.overlapMs(lease,opened)==-1; // no acknowledgement
        advance(20);
        int tail=DuoLink.overlapMs(lease,opened);
        assert tail>160 && tail<=180; // acknowledged with a short delay
        assert !DuoLink.clearStart(tail,0)&&!DuoLink.clearStart(tail,160);
        assert !DuoLink.clearStart(-1,400)&&!DuoLink.clearStart(tail,-1);
        assert DuoLink.clearStart(tail,380)&&DuoLink.clearStart(0,0);
        assert DuoLink.overlapMs(lease,opened+380)==0;
        assert DuoLink.overlapMs(null,opened)==0; // no linked speakers
        assert link.stopListening();
        noRenewals();
    }
    void quickRelease(){
        CompletableFuture<?> pending=link.startListening();
        assert !link.stopListening() && !listening(request);
        advance(20);
        assert pending.isDone() && (Long)pending.join()==0;
        noRenewals();
    }
    void staleReply(){
        reply=false;
        link.startListening();
        Intent old=request;
        advance(40);
        CompletableFuture<?> next=link.startListening();
        playback(1,old);
        assert !next.isDone() : "old mute reply unlocked a new recording";
        playback(1,request);
        assert next.isDone() && link.stopListening();
        noRenewals();
    }
    void changedPart(){
        link.startListening();
        advance(100);
        playback(2,new Intent("update").putExtra("subscription",request.getLongExtra("subscription",0)));
        assert link.available() && !link.stopListening();
        noRenewals();
    }
    void timeJump(){
        link.startListening();
        advance(20);
        now+=3600; // elapsed time advanced while the main thread could not process renewals
        advance(50);
        assert !link.stopListening() : "a late renewal cannot cover an audible gap";
        noRenewals();
    }
    void background(){
        link.startListening();
        advance(100);
        link.pause();
        assert !listening(request) && !link.available();
        noRenewals();
    }
    public static void main(String[] args){
        new MicLease().overlap();
        new MicLease().longHold();
        new MicLease().quickRelease();
        new MicLease().staleReply();
        new MicLease().changedPart();
        new MicLease().timeJump();
        new MicLease().background();
        System.out.println("PASS DuoLink 8 s without playback ticks, early release, stale reply, part, time jump and pause");
    }
}

abstract class MainActivity extends Context {
    boolean active(){return true;}
    SharedPreferences getSharedPreferences(String key,int mode){return new SharedPreferences();}
    void registerReceiver(BroadcastReceiver r,IntentFilter f,int flags){}
    void unregisterReceiver(BroadcastReceiver r){}
    abstract void sendBroadcast(Intent request,String permission,Bundle options);
}
class Companion {
    void playback(WatchSnapshot p,long aid,long cid,boolean series){}
    void endLinkedPlayer(){}
}
class GameProjection {
    static class Frame {
        Frame(byte[] data,long version){}
        Frame(byte[] data,long version,long captured,long position){}
    }
}
