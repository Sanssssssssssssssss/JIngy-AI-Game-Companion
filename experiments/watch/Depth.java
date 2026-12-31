package cn.xiaojing.duo;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Offline journal and recall-tool evaluation. Model interpretation is measured separately. */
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
    private String read(WatchMoment when,String run,String terms){
        return WatchMemory.search(journal.recent(TITLE,run,Backlog.CAPACITY),when,terms,false);
    }
    private String recall(String terms){return read(now,RUN,terms);}
    private void check(String label,boolean ok){
        checks++;if(!ok){failed++;System.out.println("MISS "+label);}
    }
    private void timed(String label,String terms,String expected,int repeats){
        long[] ns=new long[repeats];
        for(int i=0;i<repeats;i++){
            long start=System.nanoTime();
            String result=recall(terms);
            ns[i]=System.nanoTime()-start;
            check(label,result.contains(expected));
        }
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT,"%s median_ms=%.2f max_ms=%.2f n=%d%n",
            label,ns[repeats/2]/1e6,ns[repeats-1]/1e6,repeats);
    }
    private void cancel(int limit){
        int[] polls={0};
        List<Backlog.Entry> rows=journal.fetch(TITLE,RUN,0,Backlog.CAPACITY,()->++polls[0]>=limit);
        check("cancel",rows.isEmpty()&&polls[0]>=limit);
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
        cancel(12);
        timed("cold_recall","怀表,糖盒","糖盒",1);
        timed("warm_recall","怀表,糖盒","糖盒",5);
        timed("current","", "最近回答",5);
        timed("opening_bet","赌", "我赌小雪",5);
        timed("meeting","碰头", "剧院露台",5);
        timed("clue","告示", "周六停运",5);
        String changes=recall("暗门");
        timed("short_revision","暗门","西南",1);
        check("correction",changes.contains("正北")&&changes.indexOf("西南")>changes.indexOf("正北"));
        String old=recall("怀表 糖盒");
        check("previous",old.contains("沙漏")&&old.contains("糖盒")&&old.contains("第3集"));
        String back=read(clip(4,13),RUN,"碰头，告示，赌，暗门");
        check("rewind",back.contains("剧院露台")&&!back.contains("小雪")&&!back.contains("周六停运")
            &&!back.contains("西南")&&!back.contains("未知泄漏"));
        check("unknown only",read(clip(4,-1),RUN,"碰头").contains("未知泄漏")
            &&!read(clip(4,-1),RUN,"碰头").contains("剧院露台"));
        check("known only",!recall("泄漏").contains("未知泄漏")&&!recall("泄漏").contains("未来泄漏"));
        check("ambient privacy",!WatchMemory.search(journal.recent(TITLE,RUN,Backlog.CAPACITY),now,"",true).contains("\"role\":\"user\""));
        // Preserve the original five full questions. These probes measure what happens
        // when a model passes a whole utterance verbatim instead of choosing search terms.
        int verbatim=0;
        for(String[] pair:new String[][]{{MEETING,"剧院露台"},{BET,"小雪"},{CLUE,"周六停运"},
                {PREVIOUS,"糖盒"},{REVISION,"西南"}})
            if(recall(pair[0]).contains(pair[1]))verbatim++;
        System.out.printf("verbatim_questions=%d/5 cross_episode_later_row_visible=%s%n",
            verbatim,old.contains("后集泄漏"));
        check("complete questions",verbatim==5);
        cancel(8);
        add(now,"更正，暗门方位现在是东南。","后来改为东南。");
        check("append",recall("暗门").contains("后来改为东南"));
        fill(72,4);
        timed("after_72","糖盒","糖盒",1);
        check("new evidence across appends",recall("暗门").contains("后来改为东南"));
        journal.append(TITLE,"other","说好在水塔碰头。","倾听","不同存档",now.stamp());
        String other=read(now,"other","碰头");
        check("other save",other.contains("不同存档")&&!other.contains("剧院露台"));
        check("shared save",recall("碰头").contains("剧院露台")&&!recall("碰头").contains("不同存档"));
        journal.delete(TITLE,RUN);
        check("deletion",journal.recent(TITLE,RUN,1).isEmpty());
        add(now,"从头开始","重新建档");
        String restarted=recall("");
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
