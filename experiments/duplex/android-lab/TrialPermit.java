package cn.xiaojing.duo;

import java.util.function.BooleanSupplier;

/** One click, one physical sink, one lifetime. A reconnect never renews it. */
final class TrialPermit {
    final int sink;
    private final BooleanSupplier eligible;
    private volatile boolean live=true;

    TrialPermit(int sink,boolean granted,BooleanSupplier eligible){
        this.sink=sink;
        this.eligible=eligible;
        live=granted&&sink>0&&eligible.getAsBoolean();
    }
    boolean allowed(){return live&&eligible.getAsBoolean();}
    synchronized void cancel(){live=false;}
    synchronized boolean removed(int id){
        if(sink!=id)return false;
        live=false;
        return true;
    }
    // All starts, writes and resume decisions serialize with cancel(). Avoid
    // blocking reads, decoding, or acquiring the capture owner's lock here.
    synchronized boolean use(boolean connected,Runnable step){
        if(!connected||!allowed()){live=false;return false;}
        step.run();
        return true;
    }
    synchronized boolean playback(boolean connected,boolean paused,int currentId,Runnable step){
        return use(connected&&(paused||sink==currentId),step);
    }
}
