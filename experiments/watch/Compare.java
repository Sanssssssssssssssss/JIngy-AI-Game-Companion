package cn.xiaojing.duo;

import java.nio.file.*;
import java.util.*;

/** Offline comparison on Sample's numeric rows, using the actual production clock. */
public final class Compare {
    private static final class Stats {
        int calls,points,detail,concrete,noise,repeat,better;
        void show(String group,String mode){
            System.out.printf(Locale.ROOT,"%s %s calls=%d mean=%.2f detail=%d concrete=%d chatter_or_echo=%d echoes=%d better_in_cooldown=%d%n",
                group,mode,calls,points/(double)Math.max(1,calls),detail,concrete,noise,repeat,better);
        }
    }
    private static void replay(Path file,boolean ranked,Stats stats)throws Exception{
        WatchClock clock=new WatchClock();
        String label=file.getFileName().toString();
        long tick=0,last=-38000;
        int previous=0,scheduled=0;
        boolean missed=false;
        List<String> lines=Files.readAllLines(file);
        if(!"now,bullet,comment,score,repeat,concrete,chatter,baseline".equals(lines.get(0)))
            throw new IllegalArgumentException("expected Sample CSV");
        for(int i=1;i<lines.size();i++){
            long[] row=Arrays.stream(lines.get(i).split(",")).mapToLong(Long::parseLong).toArray();
            long now=row[0],bullet=row[1],reply=row[2];
            int score=(int)row[3];
            boolean echo=row[4]!=0;
            if(now<tick||now%850!=0||now>172800000||bullet>now||reply>now)throw new AssertionError("timeline");
            // Include polls without discussion, so silence is not mistaken for a seek.
            while(tick<=now){clock.update(label,tick,tick,true,1);tick+=850;}
            String slot=ranked?clock.due(now,bullet,reply,false,echo?0:score):clock.due(now,bullet,reply,false);
            if(!ranked&&slot.isEmpty()!=(row[7]==0))throw new AssertionError("baseline drift");
            // An offline diagnostic only. No later candidate is available to due().
            if(now-last<38000&&!missed&&!echo&&score>=previous+4){stats.better++;missed=true;}
            if(slot.isEmpty())continue;
            // A repeat may be present during a routine observation, never
            // the reason to advance one. Track it in the stats below.
            if(now-last<38000||ranked&&echo&&!slot.endsWith("."))throw new AssertionError("invalid cue");
            clock.take(now,slot);last=now;previous=score;missed=false;
            stats.calls++;scheduled++;stats.points+=score;
            if(score>15)stats.detail++;
            if(echo)stats.repeat++;
            if(row[6]==1||echo)stats.noise++;
            else if(row[5]==1)stats.concrete++;
        }
        System.out.printf("%s %s %d%n",label,ranked?"ranked":"first",scheduled);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0)throw new IllegalArgumentException("expected one or more Sample directories");
        for(String folder:args){
            Path root=Paths.get(folder);
            List<Path> files=new ArrayList<>();
            try(DirectoryStream<Path> dir=Files.newDirectoryStream(root,"*.csv")){for(Path file:dir)files.add(file);}
            if(files.isEmpty())throw new IllegalArgumentException("no numeric samples");
            Collections.sort(files);
            for(boolean ranked:new boolean[]{false,true}){
                Stats total=new Stats();
                for(Path file:files)replay(file,ranked,total);
                total.show(root.getFileName().toString(),ranked?"ranked":"first");
            }
        }
    }
}
