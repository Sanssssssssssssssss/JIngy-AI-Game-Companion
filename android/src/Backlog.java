package cn.xiaojing.duo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Local text transcript of confirmed deliveries, independent of review screenshots. */
final class Backlog {
    // The 64-row layout is part of the public row ID. Keep it across upgrades.
    // Even a one-character observation can cost only six formatted context units.
    private static final int BLOCK=64;
    static final int CAPACITY=768*BLOCK;
    private static final Pattern BLOCK_NAME=Pattern.compile("[0-9]{1,12}\\.jsonl");
    // One queue covers overlapping Activity lifetimes. A read is ordered after prior writes.
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"whale-backlog");t.setDaemon(true);return t;
    });
    private final File base;
    Backlog(File filesDir){base=filesDir;}

    static final class Entry {
        final long id,time;
        final String question,mood,answer,seen,routine;
        final int cue,intensity;
        Entry(long id,JSONArray row)throws JSONException{
            this.id=id;time=row.getLong(0);question=row.getString(1);
            mood=row.getString(2);answer=row.getString(3);seen=row.getString(4);
            // Older rows and plain captions have no stage directions.
            cue=row.optInt(5,0);intensity=row.optInt(6,2);
            routine=row.optString(7,"");
        }
        JSONObject view(boolean dialogue)throws JSONException{
            JSONObject row=new JSONObject().put("id",id).put("time",time).put("question",question)
                .put("mood",mood).put("answer",answer);
            if(!dialogue)return row.put("seen",seen);
            // The filter admits an empty answer only for an explicitly read caption.
            return answer.isEmpty()?row.put("answer",seen).put("reading",true):row;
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

    // A scene answer can describe a handset as a physical object. Exempt just
    // that noun in the privacy check, never a number, the question or an aside.
    private static final Pattern HANDSET=Pattern.compile("((?:[看盯刷玩拿举捧握翻]|摆弄|把玩|翻看|端详|举起|拿起|放下|掏出)着?)手机(?=[，。！？、；,.!?;]|$|(?:正在|在|一边|却|又|还在|就|正要|往)[一-鿿])");
    private static final Pattern CONTACT=Pattern.compile(
        "(?i)[\\p{N}号#]|[零〇幺一二两三四五六七八九壹贰叁肆伍陆柒捌玖]{3}|联系|通讯录|通话|拨打|短信|收件|私信|姓名|QQ|隐私|签名|好友|信箱|主页|住在|定位|账户|账号|二维码|验证码|微信|手机号|号码");
    private static String safeAnswer(String title,String q,String answer){
        String line=PlaySessions.safe(answer,8192);
        if(!line.isEmpty()||q.isEmpty()||!answer.contains("手机")
                ||!WatchMoment.VIDEO.equals(title)&&!WatchMoment.SERIES.equals(title))return line;
        return deviceAction(q,answer);
    }
    static String deviceAction(String q,String answer){
        String probe=HANDSET.matcher(answer).replaceFirst("$1设备");
        if(probe.equals(answer)||!probe.equals(PlaySessions.safe(probe,240)))return "";
        String compact=Normalizer.normalize(q+probe,Normalizer.Form.NFKC).replaceAll("[^\\p{L}\\p{N}@#]","");
        if(CONTACT.matcher(compact).find()||PlaySessions.safe(compact,480).isEmpty()
                ||PlaySessions.privateTurn(compact,""))return "";
        return answer;
    }

    void append(String title,String id,String question,String mood,String answer,String seen){
        append(title,id,question,mood,answer,seen,Performance.AUTO,null);
    }
    // Notify a viewing trace only after the privacy checks and append both succeed.
    void append(String title,String id,String question,String mood,String answer,String seen,Performance act,Runnable stored){
        File dir=directory(title,id);
        if(dir==null||answer==null||answer.length()>8192||"安静".equals(answer)
                ||question!=null&&question.length()>240||mood==null||!PlaySessions.MOODS.matcher(mood).matches())return;
        long time=System.currentTimeMillis();
        IO.execute(()->{
            String q=PlaySessions.safe(question,240),line=safeAnswer(title,q,answer);
            // Screen Markdown tables, quotes and numeric comparisons a second
            // time without their delimiters. Keep the original for recall.
            String joined=line.replace("|","").replaceAll("(?<!\\S)>(?=\\s)|(?<=\\d)\\s*[<>]\\s*(?=\\d)","");
            if(line.isEmpty()&&!answer.isEmpty()||q.isEmpty()&&question!=null&&!question.isEmpty()
                    ||!joined.equals(line)&&TextPrivacy.sensitive(joined)
                    ||PlaySessions.privateTurn(q,joined))return;
            String excerpt=PlaySessions.safe(seen,!q.isEmpty()&&line.isEmpty()?240:100);
            if(line.isEmpty()&&excerpt.isEmpty()&&q.isEmpty())return;
            JSONArray data=new JSONArray().put(time).put(q).put(mood).put(line).put(excerpt);
            if(!line.isEmpty()&&(act.cue!=0||act.intensity!=2||act.routine!=null)){
                data.put(act.cue).put(act.intensity);
                if(act.routine!=null)data.put(act.routine.optString("name"));
            }
            try{write(dir,(data.toString()+"\n").getBytes(UTF_8));}
            catch(IOException ignored){return;}
            if(stored!=null)stored.run();
        });
    }

    // Each line's id is its block number and position. Timestamps can collide or move backwards.
    private static File block(File dir,long index){return new File(dir,index+".jsonl");}
    private static long newest(File dir)throws IOException{
        long last=0;
        String[] names=dir.list();
        if(names==null&&dir.exists())throw new IOException();
        if(names!=null)for(String name:names)if(BLOCK_NAME.matcher(name).matches())
            last=Math.max(last,Long.parseLong(name.substring(0,name.length()-6)));
        return last;
    }
    private static byte[] bytes(File file)throws IOException{
        long length=file.length();
        if(length>BLOCK*65536)throw new IOException();
        byte[] data=new byte[(int)length];
        if(length!=0)try(DataInputStream in=new DataInputStream(new FileInputStream(file))){
            in.readFully(data);
        }
        return data;
    }
    private static int complete(byte[] data){
        int n=data.length;
        while(n>0&&data[n-1]!='\n')n--;
        return n;
    }
    private static final class Tail {
        final File dir;
        volatile long last;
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
            if(rows==BLOCK&&last>=CAPACITY/BLOCK)Files.deleteIfExists(block(dir,last-CAPACITY/BLOCK).toPath());
        }
    }
    // Only IO mutates the tail. The last block number lets active reads skip a directory scan.
    private static volatile Tail tail;
    private static void write(File dir,byte[] line)throws IOException{
        if(tail==null||!tail.dir.equals(dir)||block(dir,tail.last).length()!=tail.end){
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
            tail=new Tail(dir);
        }
        try{tail.append(line);}catch(IOException e){tail=null;throw e;}
    }
    private static boolean cancelled(BooleanSupplier stopped){
        return Thread.currentThread().isInterrupted()||stopped!=null&&stopped.getAsBoolean();
    }
    // Full blocks are immutable. Cache one run, only short blocks, and never the
    // writable tail. A reader holds no locks while it decodes or checks cancellation.
    private static final class Pages {
        final File dir;
        final AtomicReferenceArray<Entry[]> ring=new AtomicReferenceArray<>(CAPACITY/BLOCK);
        Pages(File dir){this.dir=dir;}
        Entry[] sealed(long index)throws IOException{
            int slot=(int)(index%ring.length());
            Entry[] hit=ring.get(slot);
            if(hit!=null&&hit[0].id==index*BLOCK+1)return hit;
            byte[] data=bytes(block(dir,index));
            Entry[] rows=decode(data,index);
            if(rows.length==BLOCK&&rows[0]!=null&&data.length<=8192)ring.set(slot,rows);
            return rows;
        }
    }
    private static volatile Pages cached;
    private static Entry[] decode(byte[] data,long index){
        if(data.length==0)return new Entry[0];
        String[] lines=new String(data,0,complete(data),UTF_8).split("\n");
        Entry[] rows=new Entry[Math.min(BLOCK,lines.length)];
        for(int i=0;i<rows.length;i++)if(!lines[i].isEmpty()){
            try{rows[i]=new Entry(index*BLOCK+i+1,new JSONArray(lines[i]));}
            catch(JSONException ignored){/* A broken row must not shift later IDs. */}
        }
        return rows;
    }
    private static Entry[] receive(Future<Entry[]> next,BooleanSupplier stopped)throws IOException{
        try{
            while(!cancelled(stopped)){
                try{return next.get(20,TimeUnit.MILLISECONDS);}
                catch(TimeoutException busy){/* Recheck the turn before waiting again. */}
            }
        }catch(InterruptedException stop){Thread.currentThread().interrupt();}
        catch(ExecutionException failed){throw new IOException(failed.getCause());}
        next.cancel(true);
        return null;
    }
    private static List<Entry> read(File dir,long before,int count,BooleanSupplier stopped,
                                    Predicate<Entry> include,ExecutorService ahead,long deadline)throws IOException{
        Tail writing=tail;
        long last=writing!=null&&writing.dir.equals(dir)?writing.last:newest(dir);
        Pages pages=cached;
        if(pages==null||!pages.dir.equals(dir))cached=pages=new Pages(dir);
        byte[] latest=bytes(block(dir,last));
        int end=complete(latest);
        long total=last*BLOCK;
        for(int i=0;i<end;i++)if(latest[i]=='\n')total++;
        long top=before==0?total:Math.min(total,before-1);
        long floor=Math.max(0,total-CAPACITY);
        List<Entry> result=new ArrayList<>((int)Math.min(count,Math.max(0,top-floor)));
        final Pages reader=pages;
        Future<Entry[]> next=null;
        // Seek directly to the requested page. Only a large index scan can prefetch
        // one sealed block. Consume it in ID order and keep the writable tail local.
        for(long b=(top-1)/BLOCK;top>floor&&b*BLOCK+BLOCK>floor&&result.size()<count;b--){
            if(deadline!=0&&System.nanoTime()-deadline>=0)break;
            Entry[] rows;
            if(next!=null){
                rows=receive(next,stopped);next=null;
                if(rows==null)return Collections.emptyList();
            }else{
                if(cancelled(stopped))return Collections.emptyList();
                final long older=b-1;
                if(ahead!=null&&count>=8*BLOCK&&older>=floor/BLOCK&&count-result.size()>BLOCK)
                    next=ahead.submit(()->reader.sealed(older));
                try{rows=b==last?decode(latest,last):pages.sealed(b);}
                catch(IOException failed){if(next!=null)next.cancel(true);throw failed;}
            }
            for(int i=rows.length-1;i>=0&&result.size()<count;i--){
                Entry e=rows[i];
                if(e!=null&&e.id<=top&&e.id>floor&&(include==null||include.test(e)))result.add(e);
            }
        }
        if(cancelled(stopped))return Collections.emptyList();
        Collections.reverse(result);
        return result;
    }
    private static boolean drained(BooleanSupplier stopped){
        try{
            Future<Boolean> ready=IO.submit(()->true);
            // Slow storage may delay older writes. A chat request can continue
            // with its in-memory turns. Explicit journal operations still wait.
            if(stopped==null)return ready.get();
            long until=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(250);
            do{
                try{return ready.get(Math.min(TimeUnit.MILLISECONDS.toNanos(20),until-System.nanoTime()),TimeUnit.NANOSECONDS);}
                catch(TimeoutException busy){if(cancelled(stopped))return false;}
            }while(System.nanoTime()<until);
        }
        catch(InterruptedException cancelled){Thread.currentThread().interrupt();}
        catch(ExecutionException failed){/* Return no entries if the writes cannot be observed. */}
        return false;
    }
    static void barrier(){drained(null);}

    // Hosts shutting down can wait for queued writes without stopping the shared worker.
    static boolean awaitIdle(long timeoutMs){
        try{return IO.submit(()->true).get(timeoutMs,TimeUnit.MILLISECONDS);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();return false;}
        catch(ExecutionException|TimeoutException failed){return false;}
    }

    // Wait only for preceding writes. Decode on the requesting thread so a deep
    // model recall cannot hold up page turns, new appends or the recent-turn fast path.
    List<Entry> recent(String title,String id,int limit){return fetch(title,id,0,limit,null);}
    List<Entry> fetch(String title,String id,long before,int limit,BooleanSupplier stopped){
        return fetch(title,id,before,limit,stopped,null);
    }
    List<Entry> fetch(String title,String id,long before,int limit,BooleanSupplier stopped,ExecutorService ahead){
        File dir=directory(title,id);
        if(dir==null||before<0||limit<=0||cancelled(stopped)||!drained(stopped))return Collections.emptyList();
        try{return read(dir,before,Math.min(CAPACITY,limit),stopped,null,ahead,0);}
        catch(IOException unreadable){return Collections.emptyList();}
    }
    // Continue from an already read row. Later writes cannot add earlier IDs.
    // Keep partial results if searching a sparse archive takes too long.
    List<Entry> olderDialogue(String title,String id,long before,int limit,Predicate<Entry> visible,BooleanSupplier stopped){
        File dir=directory(title,id);
        if(dir==null||before<=1||limit<=0||cancelled(stopped))return Collections.emptyList();
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(100);
        try{return read(dir,before,limit,stopped,e->!e.answer.isEmpty()&&visible.test(e),null,deadline);}
        catch(IOException unreadable){return Collections.emptyList();}
    }
    static final String EMPTY_PAGE="{\"rows\":[],\"before\":0,\"more\":false}";
    static final String PAGE_ERROR="{\"rows\":[],\"before\":0,\"more\":false,\"error\":true}";
    String page(String title,String id,long before,int limit){
        return page(title,id,before,limit,null,null);
    }
    // Select before counting rows, so a long stretch of silent observations
    // never makes a page look empty while earlier dialogue is still available.
    String page(String title,String id,long before,int limit,Predicate<Entry> include,BooleanSupplier stopped){
        File dir=directory(title,id);
        if(dir==null||before<0||limit<=0||cancelled(stopped))return EMPTY_PAGE;
        if(!drained(stopped))return PAGE_ERROR;
        int n=Math.min(80,limit);
        try{
            List<Entry> data=read(dir,before,n+1,stopped,include,null,0);
            if(data.isEmpty())return EMPTY_PAGE;
            boolean more=data.size()>n;
            if(more)data.remove(0);
            JSONArray rows=new JSONArray();
            for(Entry row:data)rows.put(row.view(include!=null));
            return new JSONObject().put("rows",rows).put("more",more)
                    .put("before",more?data.get(0).id:0L).toString();
        }catch(IOException|JSONException unreadable){return PAGE_ERROR;}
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
            cached=null;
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
        if(files!=null)for(File f:files)if(BLOCK_NAME.matcher(f.getName()).matches())f.delete();
        dir.delete();
    }
}
