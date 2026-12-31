package cn.xiaojing.duo;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** Real 64-line JSONL fixtures, including already rotated journals from the 8192-row release. */
public final class ArchiveCapacity {
    private static final String GAME="风铃山道";
    private static final int BLOCK=64;

    private static Path fixture(Path root,String run,int start,int blocks)throws Exception{
        Path dir=Files.createDirectories(root.resolve("backlog").resolve(PlaySessions.key(GAME)).resolve(run));
        // Collision of every timestamp is intentional. Even the shortest one-letter pages
        // should fill a long recap when consecutive duplicate observations are collapsed.
        String rows=("[1700000000000,\"\",\"倾听\",\"\",\"a\"]\n"
                    +"[1700000000000,\"\",\"倾听\",\"\",\"b\"]\n").repeat(BLOCK/2);
        for(int b=start;b<start+blocks;b++)Files.writeString(dir.resolve(b+".jsonl"),rows);
        return dir;
    }

    private static void migrated(Path root,Backlog log)throws Exception{
        String run="preupgrade";
        int first=1400,blocks=8192/BLOCK;
        Path dir=fixture(root,run,first,blocks);
        Path end=dir.resolve((first+blocks-1)+".jsonl");
        Files.writeString(end,"[1700000000000,\"damaged",StandardOpenOption.APPEND);
        long base=(long)first*BLOCK;
        List<Backlog.Entry> old=log.recent(GAME,run,Integer.MAX_VALUE);
        assert old.size()==8192&&old.get(0).id==base+1;
        for(int i=0;i<BLOCK;i++)log.append(GAME,run,"老地方","开心","又见面啦","山口");
        List<Backlog.Entry> added=log.recent(GAME,run,Integer.MAX_VALUE);
        assert added.size()==8192+BLOCK&&added.get(0).id==base+1;
        assert Files.readString(end).endsWith("\n");
        assert added.get(8192).id==base+8193&&added.get(8192).answer.equals("又见面啦");
        JSONObject page=new JSONObject(log.page(GAME,run,base+4,8));
        assert !page.getBoolean("more")&&page.getJSONArray("rows").length()==3;
    }

    private static void large(Path root,Backlog log)throws Exception{
        String run="campaign";
        int n=Backlog.CAPACITY;
        Path dir=fixture(root,run,0,n/BLOCK);
        long t=System.nanoTime();
        List<Backlog.Entry> all=log.fetch(GAME,run,0,Integer.MAX_VALUE,()->false);
        long cold=System.nanoTime()-t;
        assert all.size()==n&&n>=32768;
        for(int i=0;i<n;i++){
            Backlog.Entry r=all.get(i);
            assert r.id==i+1&&r.seen.equals(i%2==0?"a":"b");
        }
        t=System.nanoTime();
        assert log.recent(GAME,run,n).size()==n;
        long warm=System.nanoTime()-t;
        assert log.recent(GAME,run,32768).get(0).id==n-32768+1;
        t=System.nanoTime();
        for(int j=0;j<24;j++)assert log.recent(GAME,run,96).get(0).id==n-95;
        long small=(System.nanoTime()-t)/24;
        System.out.printf(Locale.ROOT,"archive rows=%d bytes=%d cold_ms=%.2f warm_ms=%.2f recent96_ms=%.2f%n",
                n,Files.size(dir.resolve("0.jsonl"))*(n/BLOCK),cold/1e6,warm/1e6,small/1e6);
        long before=log.recent(GAME,run,128).get(0).id;
        t=System.nanoTime();
        assert log.olderDialogue(GAME,run,before,50,e->true,()->false).isEmpty();
        long sparseWarm=System.nanoTime()-t;
        log.recent(GAME,"preupgrade",1); // Switching runs drops the decoded blocks.
        before=log.recent(GAME,run,128).get(0).id;
        t=System.nanoTime();
        assert log.olderDialogue(GAME,run,before,50,e->true,()->false).isEmpty();
        System.out.printf(Locale.ROOT,"silent archive backfill rows=%d cold_ms=%.2f warm_ms=%.2f%n",
                n,(System.nanoTime()-t)/1e6,sparseWarm/1e6);

        // Pause a deep read, then confirm that append and short reads do not queue behind it.
        AtomicInteger checked=new AtomicInteger();
        CountDownLatch entered=new CountDownLatch(1),resume=new CountDownLatch(1);
        FutureTask<List<Backlog.Entry>> task=new FutureTask<>(()->log.fetch(GAME,run,0,n,()->{
            if(checked.incrementAndGet()!=6)return false;
            entered.countDown();
            try{if(!resume.await(4,TimeUnit.SECONDS))throw new AssertionError("blocked IO");}
            catch(InterruptedException e){throw new AssertionError(e);}
            return true;
        }));
        new Thread(task).start();
        try{
            assert entered.await(3,TimeUnit.SECONDS);
            log.append(GAME,run,"还记得吗","倾听","桥上见。","");
            assert log.recent(GAME,run,1).get(0).id==n+1;
        }finally{resume.countDown();}
        assert task.get(2,TimeUnit.SECONDS).isEmpty()&&checked.get()==6;
        JSONObject oldest=new JSONObject(log.page(GAME,run,4,5));
        assert oldest.getJSONArray("rows").length()==2;
        assert oldest.getJSONArray("rows").getJSONObject(0).getLong("id")==2;
        assert Files.exists(dir.resolve("0.jsonl"));
        for(int i=1;i<BLOCK;i++)log.append(GAME,run,"再见","倾听","再见。","");
        List<Backlog.Entry> rolled=log.recent(GAME,run,Integer.MAX_VALUE);
        assert rolled.size()==n&&rolled.get(0).id==BLOCK+1&&rolled.get(n-1).id==n+BLOCK;
        assert !Files.exists(dir.resolve("0.jsonl"));
        assert log.recent(GAME,"preupgrade",1).get(0).answer.equals("又见面啦");
        assert log.recent(GAME,run,n).get(0).id==BLOCK+1;
        log.delete(GAME,run);
        assert log.recent(GAME,run,n).isEmpty()&&!Files.exists(dir);
        // Reusing a run ID must not expose a cached page from the old run.
        for(int i=0;i<2*BLOCK+1;i++)log.append(GAME,run,"新一局","倾听","风停了。","");
        List<Backlog.Entry> fresh=log.recent(GAME,run,n);
        assert fresh.size()==2*BLOCK+1&&fresh.get(0).id==1;
        for(Backlog.Entry row:fresh)assert row.answer.equals("风停了。");
    }

    static void check()throws Exception{
        Path root=Files.createTempDirectory("archive-capacity-");
        Backlog log=new Backlog(root.toFile());
        try{
            String table="> Chapter 3\n| Region | Item |\n|---|---|\n"+"| West | Map |\n".repeat(12)+"8 > 3";
            log.append(GAME,"tables","哪儿有图？","讲解",table,"");
            log.append(GAME,"tables","别保存","讲解","api|key=example","");
            log.append(GAME,"tables","别保存","讲解","联|系方式","");
            log.append(GAME,"tables","别保存","讲解","123|456","");
            log.append(GAME,"tables","别保存","讲解","<hidden>","");
            log.append(GAME,"tables","别保存","讲解","123 > 456","");
            List<Backlog.Entry> saved=log.recent(GAME,"tables",4);
            assert saved.size()==1&&saved.get(0).answer.equals(table.replace('\n',' ').trim());
            migrated(root,log);
            large(root,log);
        }finally{
            log.clear(GAME);
            Backlog.barrier();
            Files.deleteIfExists(root.resolve("backlog"));
            Files.deleteIfExists(root);
        }
        System.out.println("PASS archive_capacity migration, recovery, cancellation, pagination, rotation, deletion");
    }
    public static void main(String... args)throws Exception{check();}
}
