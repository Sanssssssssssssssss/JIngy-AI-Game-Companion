package cn.xiaojing.duo;

/** Sample twice before retaining a page. Short bursts are confined to the Duo reader. */
final class PageCadence {
    static final int IDLE=1800;
    private static final int CONFIRM=520, FAST=680;
    private long fastUntil,eligible,confirmAfter;
    private int[] last;
    private int interval=IDLE;
    boolean first(){return last==null;}
    int delay(){return interval;}
    void reading(long now){fastUntil=now+5400;eligible=now+12000;}
    boolean inspect(int[] key,long now,boolean duo){
        boolean stable=!PageHistory.changed(key,last);
        last=key;
        if(!stable && duo && now>=eligible)reading(now);
        boolean burst=duo && now<fastUntil;
        interval=burst?FAST:IDLE;
        if(!stable && (burst || now>=confirmAfter)){
            interval=duo?CONFIRM:650;
            confirmAfter=now+2150;
        }
        return stable;
    }
}
