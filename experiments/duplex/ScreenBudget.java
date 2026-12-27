package cn.xiaojing.duo;

/** Simulate upper bounds on automatic requests. Never opens a screen or connection. */
public final class ScreenBudget {
    public static void main(String[] args) {
        replay("no-source", 0, false, false);
        replay("still-only", 0, true, false);
        replay("sparse-chat", 45000, false, false);
        replay("busy-chat", 1000, true, false);
        replay("mixed", 45000, true, true);
    }

    static void replay(String label, int frequency, boolean share, boolean interruptions) {
        WatchClock clock = new WatchClock();
        long pos=0, previous=-100000, lastUser=-100000;
        int ticks=0, scheduled=0, rejected=0, paused=0;
        int pending=-1, rewinds=0;
        for (long now=0; now<1800000; now+=850) {
            ticks++;
            boolean running=!interruptions || now<600000 || now>=720000;
            if (!running) paused++;
            if (running) pos+=850;
            if (interruptions && rewinds<2 && now>300000L+rewinds*750000L &&
                pending>=0 && now-previous==1700) {
                pos-=75000;
                rewinds++;
            }
            clock.update("episode",now,pos,running,1f);
            if (interruptions && ticks%93==0) {
                clock.player(now);
                lastUser=now;
            }
            if (pending>=0 && now-previous>=3400) {
                if (!clock.fresh(pending,previous,now)) rejected++;
                pending=-1;
            }
            long bullet=frequency>0?pos-pos%frequency:-1;
            String slot=clock.due(now,bullet,-1,share);
            if (slot.isEmpty()) continue;
            if (!running || now-previous<38000 || now-lastUser<24000 ||
                (frequency==0 && (!share || now-previous<85000))) throw new AssertionError(label);
            pending=clock.generation;
            previous=now;
            clock.take(now,slot);
            scheduled++;
        }
        if (rejected<rewinds || (interruptions && rewinds!=2)) throw new AssertionError("stale seek");
        System.out.printf("%s polls=%d pause=%d auto=%d frameCap=%d staleAt3400ms=%d%n",
            label,ticks,paused,scheduled,share?scheduled:0,rejected);
    }
}
