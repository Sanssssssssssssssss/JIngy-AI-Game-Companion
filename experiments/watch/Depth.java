package cn.xiaojing.duo;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Offline long-run comparison. Exercise the real bounded text journal and prompt trim. */
final class Depth {
    private static final String RUN="watch",TITLE=WatchMoment.SERIES;
    private static final String PREVIOUS="上一集我们给黄铜怀表起的外号是什么？";
    private static final String MEETING="本集开场咱们说好在哪里碰头？";
    private static final String BET="最初咱们押谁会先到港来着？";
    private static final String CLUE="一开始水塔旁边的告示怎么写的？";
    private static final String REVISION="前面咱们更正的暗门方位是哪边？";
    private static final WatchMoment now=clip(4,4800);
    private final Backlog journal;
    private int checks,failed;
    private static WatchMoment clip(int episode,int sec){
        return new WatchMoment(true,"轮渡 第"+episode+"集","ep"+episode,sec*1000L,true,1,"","");
    }
    private Depth(File dir){journal=new Backlog(dir);}
    private void add(WatchMoment clip,String q,String a){
        journal.append(TITLE,RUN,q,"倾听",a,clip.stamp());
    }
    private void fill(int count,int ep){
        for(int i=0;i<count;i++)
            add(clip(ep,130+i%4300),"他们正在栈桥上散步，远处的汽笛又响了。","渡轮靠岸，岸边排起长队。第"+i+"次。");
    }
    private String read(WatchMoment clip,String run,String query,boolean screen,BooleanSupplier stop){
        List<DialogueContext.Round> rounds=WatchMemory.read(clip,journal,run,false,query,screen,stop);
        assert rounds.size()<=8;
        DialogueContext.bound(rounds,screen,false);
        StringBuilder text=new StringBuilder();
        for(DialogueContext.Round r:rounds)text.append(r.player).append('/').append(r.answer).append('\n');
        return text.toString();
    }
    private String recall(String q){return read(now,RUN,q,true,()->false);}
    private void scope(){
        // Insertion order A → B → A. Even an explicit previous-work question
        // from A must not see B, including when B lies in a different block.
        String visit=read(clip(3,4600),RUN,"上集约好碰头时说了什么？",false,()->false);
        check("return to previous item",!visit.contains("剧院露台")&&!visit.contains("以西南为准")&&!visit.contains("泄漏"));
        check("unknown time only",read(clip(4,-1),RUN,MEETING,false,()->false).equals(
                "[片内 ?] 说好在水塔碰头。/未知泄漏\n"));
        check("scope after visit",recall(PREVIOUS).contains("糖盒"));
    }
    private void check(String label,boolean ok){
        checks++;if(!ok){failed++;System.out.println("MISS "+label);}
    }
    private void timing(String label,String query,int repeats){
        long[] ns=new long[repeats];
        int hits=0;
        for(int i=0;i<repeats;i++){
            long start=System.nanoTime();
            String result=recall(query);
            ns[i]=System.nanoTime()-start;
            if(result.isEmpty())throw new AssertionError(label);
            if(query.equals(PREVIOUS)&&result.contains("糖盒"))hits++;
        }
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT,"%s median_ms=%.2f max_ms=%.2f n=%d%s%n",
            label,ns[repeats/2]/1e6,ns[repeats-1]/1e6,repeats,query.equals(PREVIOUS)?" hits="+hits:"");
    }
    private void exercise(int n){
        fill(n/3,2);
        add(clip(3,11),"黄铜怀表就叫沙漏。","沙漏记下了。");
        add(clip(3,21),"不对，改叫糖盒。","行，改成糖盒。");
        fill(n/6,3);
        add(clip(4,9),"咱们说好在剧院露台碰头。","到时带张地图。");
        add(clip(4,15),"我押阿江先到港，你呢？","我赌小雪。");
        add(clip(4,24),"水塔旁边的告示写着周六停运。","记下了。");
        add(clip(4,33),"暗门方位在正北。","好的。");
        add(clip(4,36),"更正，暗门方位换成西南。","以西南为准。");
        fill(n/2,4);
        add(clip(5,2),"黄铜怀表改叫银瓶，水塔停运。","后集泄漏");
        add(clip(4,5100),"我押西南的暗门在剧院露台。","未来泄漏");
        add(clip(4,-1),"说好在水塔碰头。","未知泄漏");
        add(clip(4,4530),"给我念出这句。","最近回答");
        Backlog.barrier();
        long count=journal.recent(TITLE,RUN,1).get(0).id;
        assert count==n/3+n/6+n/2+11:count;
        System.out.println("rows="+count);
        timing("current", "接着看吧",7);
        timing("prediction_about_next", "你猜接下来谁会开船？",5);
        int[] coldPolls={0};
        check("cancel cold",read(now,RUN,PREVIOUS,true,()->++coldPolls[0]>=12).isEmpty()&&coldPolls[0]>=12);
        timing("previous_first",PREVIOUS,1);
        timing("previous_repeat",PREVIOUS,5);
        timing("same_bet",BET,5);
        timing("same_meeting",MEETING,5);
        timing("same_detail",CLUE,5);
        check("meeting",recall(MEETING).contains("剧院露台"));
        check("bet",recall(BET).contains("我赌小雪"));
        check("detail",recall(CLUE).contains("周六停运"));
        check("correction",recall(REVISION).contains("以西南为准"));
        String old=recall(PREVIOUS);
        check("previous",old.contains("沙漏")&&old.contains("糖盒")&&old.contains("[旧片 00:11]"));
        for(String q:new String[]{MEETING,BET,CLUE,PREVIOUS,REVISION,"接着看吧"}){
            String hit=recall(q);
            check("recent and isolated "+q,hit.contains("最近回答")&&!hit.contains("泄漏")
                &&(q.equals(PREVIOUS)||!hit.contains("另一次观看")));
            String reverse=read(clip(4,13),RUN,q,true,()->false);
            check("rewind "+q,reverse.contains("剧院露台")&&!reverse.contains("小雪")
                &&!reverse.contains("泄漏")&&!reverse.contains("周六停运")&&!reverse.contains("西南"));
        }
        check("no automatic player quotes",WatchMemory.read(now,journal,RUN,true,MEETING,false,()->false).isEmpty());
        scope();
        int[] polls={0};
        long start=System.nanoTime();
        String aborted=read(now,RUN,PREVIOUS,true,()->++polls[0]>=8);
        System.out.printf(Locale.ROOT,"cancel_ms=%.2f polls=%d%n",(System.nanoTime()-start)/1e6,polls[0]);
        check("cancel",aborted.isEmpty()&&polls[0]>=8);
        add(now,"更正，暗门方位现在是东南。","后来改为东南。");
        check("append",recall(REVISION).contains("后来改为东南"));
        fill(72,4);
        timing("after_72",PREVIOUS,1);
        check("prior across appends",recall(PREVIOUS).contains("糖盒"));
        check("new evidence across appends",recall(REVISION).contains("后来改为东南"));
        journal.append(TITLE,"other","说好在水塔碰头。","倾听","不同存档",now.stamp());
        String other=read(now,"other",MEETING,true,()->false);
        check("other save",other.contains("不同存档")&&!other.contains("剧院露台"));
        check("shared save",recall(MEETING).contains("剧院露台")&&!recall(MEETING).contains("不同存档"));
        journal.delete(TITLE,RUN);
        check("deletion",recall(MEETING).isEmpty());
        add(now,"从头开始","重新建档");
        String restarted=recall(PREVIOUS);
        check("recreate",restarted.contains("重新建档")&&!restarted.contains("糖盒"));
        journal.clear(TITLE);Backlog.barrier();
        System.out.printf("passed=%d total=%d%n",checks-failed,checks);
        if(failed!=0)throw new AssertionError("failed checks="+failed);
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("watch-depth-");
        new Depth(dir.toFile()).exercise(args.length==0?12288:Integer.parseInt(args[0]));
    }
}
