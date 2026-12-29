package cn.xiaojing.duo;

import android.content.Intent;
import android.os.*;
import static android.os.SystemClock.now;

/** Exercise the real Messenger client with a player whose clock is stopped. */
public final class PausedFrames extends MicLease {
    enum Case { READY, LEGACY, EMPTY, BUSY, AGAIN, PASSIVE, PLAYING, WRONG_UID, CANCEL, SEEK, RESUME,
        REVOKE, EXPIRED, MOVED, UNSTAMPED }
    private final Case test;
    private final Messenger reader=new Messenger(new Handler(null,this::receive));
    private int asks;
    private void tick(boolean playing,boolean changing){
        link.onReceive(this,new Intent("cn.xiaojing.duo.WATCH_PLAYBACK")
                .putExtra("subscription",request.getLongExtra("subscription",0))
                .putExtra("stamp",now).putExtra("aid",7L).putExtra("cid",1L)
                .putExtra("position",4000L).putExtra("playing",playing)
                .putExtra("reader",reader).putExtra("changing",changing));
    }
    private boolean receive(Message msg){
        asks++;
        assert asks<=2;
        assert msg.getData().getLong("subscription")==request.getLongExtra("subscription",0);
        assert msg.getData().containsKey("pausedPositionMs")==(test!=Case.PASSIVE&&test!=Case.PLAYING);
        Message reply=Message.obtain(null,1,msg.arg1,0);
        reply.sendingUid=test==Case.WRONG_UID?8001:7001;
        Bundle data=reply.getData();
        data.putLong("cid",1);
        if(asks==2)assert msg.getData().getLong("pausePermit")==41;
        if(asks==1&&test!=Case.READY&&test!=Case.LEGACY||test==Case.AGAIN){
            data.putByteArray("jpeg",new byte[0]);
            if(test!=Case.EMPTY){
                data.putLong("pausePermit",41);
                data.putLong("retryAtMs",now+500);
            }
            now+=500;
            if(test==Case.CANCEL)companion.turn++;
            if(test==Case.SEEK){tick(false,true);tick(false,false);}
            if(test==Case.RESUME)tick(true,false);
            if(test==Case.REVOKE)link.pause();
        }else{
            if(test==Case.EXPIRED)now+=751;
            data.putByteArray("jpeg",new byte[]{-1,-40,-1,-39});
            if(test!=Case.LEGACY&&test!=Case.UNSTAMPED){
                data.putLong("frameStampMs",now);
                data.putLong("framePositionMs",test==Case.MOVED?4001:4000);
            }
        }
        try{msg.replyTo.send(reply);}catch(RemoteException e){throw new AssertionError(e);}
        return true;
    }
    PausedFrames(Case test){
        this.test=test;
        tick(test==Case.PLAYING,false);
        GameProjection.Frame result=link.frame(link.version(),test==Case.PASSIVE,7,test==Case.PLAYING?-1:4000);
        boolean retry=test==Case.BUSY||test==Case.AGAIN||test==Case.EXPIRED||test==Case.MOVED||test==Case.UNSTAMPED;
        assert asks==(retry?2:1):test;
        assert (result!=null)==(test==Case.READY||test==Case.LEGACY||test==Case.BUSY):test;
        link.pause();
    }
    public static void main(String[] args){
        for(Case test:Case.values())new PausedFrames(test);
        System.out.println("PASS DuoLink paused frames, single retry, old player, consent, identity, timing and cancellation");
    }
}
