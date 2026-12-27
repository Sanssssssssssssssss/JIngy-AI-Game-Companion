package cn.xiaojing.duo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Local text transcript of confirmed deliveries, independent of review screenshots. */
final class Backlog {
    private static final int BLOCK=64, LIMIT=8192;
    // One queue covers overlapping Activity lifetimes. A read is ordered after prior writes.
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"whale-backlog");t.setDaemon(true);return t;
    });
    private final File base;
    Backlog(File filesDir){base=filesDir;}

    static final class Entry {
        final long id,time;
        final String question,mood,answer,seen;
        Entry(long id,JSONArray row)throws JSONException{
            this.id=id;time=row.getLong(0);question=row.getString(1);
            mood=row.getString(2);answer=row.getString(3);seen=row.getString(4);
        }
        JSONObject view()throws JSONException{
            return new JSONObject().put("id",id).put("time",time).put("question",question)
                .put("mood",mood).put("answer",answer).put("seen",seen);
        }
    }
    private static File game(File base,String key){
        return base!=null&&key!=null&&key.matches("[A-Za-z0-9_-]{43}")?
            new File(new File(base,"backlog"),key):null;
    }
    private static File run(File folder,String id){
        return folder!=null&&id!=null&&id.matches("[A-Za-z0-9_-]{1,64}")?new File(folder,id):null;
    }
    private File directory(String title,String id){return run(game(base,PlaySessions.key(title)),id);}

    void append(String title,String id,String question,String mood,String answer,String seen){
        File dir=directory(title,id);
        if(dir==null||answer==null||answer.length()>240||"安静".equals(answer)
                ||question!=null&&question.length()>240||mood==null||!PlaySessions.MOODS.matcher(mood).matches())return;
        long time=System.currentTimeMillis();
        IO.execute(()->{
            String q=PlaySessions.safe(question,240),line=PlaySessions.safe(answer,240);
            if(line.isEmpty()&&!answer.isEmpty()||q.isEmpty()&&question!=null&&!question.isEmpty()
                    ||(q+line).matches(".*(?:我叫|我住|账户|联系方式|[<>|]).*"))return;
            String excerpt=PlaySessions.safe(seen,100);
            if(line.isEmpty()&&excerpt.isEmpty()&&q.isEmpty())return;
            JSONArray data=new JSONArray().put(time).put(q).put(mood).put(line).put(excerpt);
            try{write(dir,(data.toString()+"\n").getBytes(UTF_8));}
            catch(IOException ignored){/* Storage failure must not interrupt live speech. */}
        });
    }

    // Each line's id is its block number and position. Timestamps can collide or move backwards.
    private static File block(File dir,long index){return new File(dir,index+".jsonl");}
    private static long newest(File dir)throws IOException{
        long last=0;
        String[] names=dir.list();
        if(names==null&&dir.exists())throw new IOException();
        if(names!=null)for(String name:names)if(name.matches("[0-9]{1,12}\\.jsonl"))
            last=Math.max(last,Long.parseLong(name.substring(0,name.length()-6)));
        return last;
    }
    private static byte[] bytes(File file)throws IOException{
        if(file.length()>BLOCK*8192)throw new IOException();
        return file.exists()?Files.readAllBytes(file.toPath()):new byte[0];
    }
    private static int complete(byte[] data){
        int n=data.length;
        while(n>0&&data[n-1]!='\n')n--;
        return n;
    }
    private static final class Tail {
        final File dir;
        long last;
        int end,rows;
        Tail(File dir)throws IOException{
            this.dir=dir;last=newest(dir);
            byte[] data=bytes(block(dir,last));
            end=complete(data);
            for(int i=0;i<end;i++)if(data[i]=='\n')rows++;
            if(end<data.length)try(RandomAccessFile file=new RandomAccessFile(block(dir,last),"rw")){
                file.setLength(end); // Recover only the torn final line.
            }
        }
        void append(byte[] line)throws IOException{
            if(rows==BLOCK){last++;end=rows=0;}
            try(FileOutputStream stream=new FileOutputStream(block(dir,last),true)){
                stream.write(line);
            }
            end+=line.length;rows++;
            // A partly visible block is retained until its final row leaves the window.
            if(rows==BLOCK&&last>=LIMIT/BLOCK)Files.deleteIfExists(block(dir,last-LIMIT/BLOCK).toPath());
        }
    }
    // Only accessed on IO. Re-open after activity changes, deletion, or a torn write.
    private static Tail tail;
    private static void write(File dir,byte[] line)throws IOException{
        if(tail==null||!tail.dir.equals(dir)||block(dir,tail.last).length()!=tail.end){
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
            tail=new Tail(dir);
        }
        try{tail.append(line);}catch(IOException e){tail=null;throw e;}
    }
    private static List<Entry> read(File dir,long before,int count,java.util.function.BooleanSupplier stopped)throws IOException{
        long last=newest(dir);
        byte[] tail=bytes(block(dir,last));
        int end=complete(tail);
        long total=last*BLOCK;
        for(int i=0;i<end;i++)if(tail[i]=='\n')total++;
        long top=before==0?total:Math.min(total,before-1);
        long floor=Math.max(0,total-LIMIT);
        LinkedList<Entry> result=new LinkedList<>();
        // Seek directly to the requested page. Never reparse the intervening dialogue.
        for(long b=(top-1)/BLOCK;top>floor&&b*BLOCK+BLOCK>floor&&result.size()<count;b--){
            if(Thread.currentThread().isInterrupted()||stopped!=null&&stopped.getAsBoolean())return Collections.emptyList();
            byte[] data=b==last?tail:bytes(block(dir,b));
            String[] lines=new String(data,0,complete(data),UTF_8).split("\n");
            for(int i=lines.length-1;i>=0&&result.size()<count;i--){
                long id=b*BLOCK+i+1;
                if(id>top||id<=floor||lines[i].isEmpty())continue;
                try{result.addFirst(new Entry(id,new JSONArray(lines[i])));}
                catch(JSONException ignored){/* Keep the other complete rows readable. */}
            }
        }
        return new ArrayList<>(result);
    }
    private static boolean drained(boolean prompt){
        try{
            Future<Boolean> ready=IO.submit(()->true);
            // Slow storage may delay older writes. A chat request can continue
            // with its in-memory turns. Explicit journal operations still wait.
            return prompt?ready.get(250,TimeUnit.MILLISECONDS):ready.get();
        }
        catch(InterruptedException cancelled){Thread.currentThread().interrupt();}
        catch(ExecutionException|TimeoutException failed){/* Return no entries if the writes cannot be observed. */}
        return false;
    }
    static void barrier(){drained(false);}

    // Wait only for preceding writes. Decode on the requesting thread so a deep
    // model recall cannot hold up page turns, new appends or the 16-line fast path.
    List<Entry> recent(String title,String id,int limit){return fetch(title,id,0,limit,null);}
    List<Entry> fetch(String title,String id,long before,int limit,java.util.function.BooleanSupplier stopped){
        File dir=directory(title,id);
        if(dir==null||limit<=0||!drained(stopped!=null))return Collections.emptyList();
        try{return read(dir,before,Math.min(LIMIT,limit),stopped);}
        catch(IOException unreadable){return Collections.emptyList();}
    }
    String page(String title,String id,long before,int limit){
        File dir=directory(title,id);
        String empty="{\"rows\":[],\"before\":0,\"more\":false}";
        if(dir==null||before<0||limit<=0||!drained(false))return empty;
        int n=Math.min(80,limit);
        try{
            List<Entry> data=read(dir,before,n+1,null);
            boolean more=data.size()>n;
            if(more)data.remove(0);
            JSONArray rows=new JSONArray();
            for(Entry row:data)rows.put(row.view());
            return new JSONObject().put("rows",rows).put("more",more)
                    .put("before",more?data.get(0).id:0L).toString();
        }catch(IOException|JSONException unreadable){return "{\"rows\":[],\"before\":0,\"more\":false,\"error\":true}";}
    }
    void delete(String title,String id){
        if(id!=null&&!id.isEmpty())prune(base,PlaySessions.key(title),id);
    }
    void clear(String title){prune(base,PlaySessions.key(title),"");}
    static void prune(File base,String gameKey,String id){
        File folder=game(base,gameKey);
        if(folder==null||id==null)return;
        IO.execute(()->{
            tail=null;
            if(id.isEmpty()){
                String[] runs=folder.list();
                if(runs!=null)for(String name:runs)remove(run(folder,name));
                folder.delete();
            }else remove(run(folder,id));
        });
    }
    private static void remove(File dir){
        if(dir==null||Files.isSymbolicLink(dir.toPath()))return;
        File[] files=dir.listFiles();
        if(files!=null)for(File f:files)if(f.getName().matches("[0-9]{1,12}\\.jsonl"))f.delete();
        dir.delete();
    }
}
