package cn.xiaojing.duo;

/** Two recent, visibly different samples from a single approved window. No disk writes. */
final class WatchFrames {
    private static final long LIFE=12000;
    private PageHistory pages=PageHistory.EMPTY;
    private long due,latest=-1,window=-1;
    private int[] last,offered;
    private int quiet;

    // Called on the main thread. Replace this instance on a seek or window change.
    synchronized boolean ready(long now,long version){
        if(window!=version){
            window=version;due=0;last=offered=null;quiet=0;latest=-1;pages=PageHistory.EMPTY;
        }
        if(latest>=0){
            pages=pages.expire(version,now,LIFE);
            if(now-latest>=LIFE){last=null;quiet=0;latest=-1;pages=PageHistory.EMPTY;}
        }
        return version>=0&&now>=due;
    }
    void started(long now){due=now+2550;}
    void retain(byte[] jpeg,int[] key,long version,long now){
        if(now<latest||version<0||jpeg==null||!usable(key))return;
        quiet=PageHistory.sameLine(key,last)?quiet+1:0;
        last=key;latest=now;
        due=now+(quiet>=2?4900:2350);
        pages=pages.retain(jpeg,key,version,now);
    }
    PageHistory snapshot(){return pages;}

    // The signature uses a 0..1020 luma scale. Blank protected surfaces are not evidence.
    static boolean usable(int[] key){
        if(key==null||key.length!=80*48)return false;
        int ink=0,light=0;
        for(int v:key){
            if(v>65)light++;
            if(v<960)ink++;
        }
        return ink>=24&&light>=24;
    }
    synchronized boolean offer(int[] key){
        if(!usable(key)||PageHistory.sameLine(key,offered))return false;
        offered=key;
        return true;
    }
    static byte[] previous(PageHistory saved,String question,int[] current,long version,long now){
        if(!usable(current)||question==null||!question.matches("(?s).*(?:刚|之前|方才|前一|上一|上句|上次|前后|开始|先前|原来|本来|为什|怎么|咋|为啥|变化|变了|不同|对比|比起|突然|又|还记得).*"))
            return null;
        PageHistory.Page first=saved.previous(current,version,now);
        return first!=null&&now-first.at<LIFE?first.image:null;
    }
}
