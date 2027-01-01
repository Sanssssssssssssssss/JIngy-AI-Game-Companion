package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** A rolling local journal and five independently pinned snapshots. */
final class TurnLog {
    private static final int RECENT_LIMIT=50;
    private static final int MAX_BODY=6*1024*1024;
    private static final Pattern SECRET=Pattern.compile("(?i)(?:rc-|sk-|user_)[a-z0-9_-]{12,}|bearer\\s+\\S+|authorization\\s*:");
    private final File dir,rolling,journeys;
    private String journey="";
    private int ordinal;
    private int micClient=-1;
    // A video turn can keep the text and delivery timings, but not the captured pixels.
    // Rebuild only the text pieces. An unfamiliar payload is never saved as a fallback.
    private static byte[] videoText(byte[] packet,String notes){
        try{
            JSONObject root=new JSONObject(new String(packet,UTF_8));
            JSONArray messages=root.getJSONArray("messages");
            boolean found=notes.isEmpty();
            for(int i=0;i<messages.length();i++){
                JSONObject m=messages.getJSONObject(i);
                if(m.get("content") instanceof String){
                    String raw=m.getString("content");
                    if(!notes.isEmpty()&&raw.contains(notes)){
                        found=true;
                        m.put("content",raw.replace(notes,"[短记已隐去]"));
                    }
                    continue;
                }
                JSONArray parts=m.getJSONArray("content");
                JSONArray text=new JSONArray();
                for(int j=0;j<parts.length();j++){
                    JSONObject part=parts.getJSONObject(j);
                    if(!"text".equals(part.optString("type")))continue;
                    String raw=part.getString("text");
                    if(!notes.isEmpty()&&raw.contains(notes)){
                        found=true;
                        raw=raw.replace(notes,"[短记已隐去]");
                    }
                    text.put(new JSONObject().put("type","text").put("text",raw));
                }
                m.put("content",text);
            }
            if(!found)return null;
            String value=root.toString();
            return value.contains("data:image/")||value.contains("image_url")?null:value.getBytes(UTF_8);
        }catch(JSONException malformed){return null;}
    }

    private volatile int archived;
    private int pending;
    static final String ARCHIVE="journeys";
    // Only complete turns enter the long run. The rolling journal can be evicted independently.
    synchronized String beginRun(){
        if(!ready||!enabled)return "请先打开图文记录。";
        if(!journey.isEmpty())return "长测正在记录。";
        journey=UUID.randomUUID().toString();
        ordinal=0;
        return "从下一轮开始记录，结束后可导出。";
    }
    synchronized String endRun(){
        journey="";
        return pending>0?"已停止，当前轮结束后可导出。":"已停止记录。";
    }
    synchronized boolean canExport(){return ready&&journey.isEmpty()&&pending==0&&archived>0;}
    private File[] runs(){
        File[] files=journeys.listFiles((f,n)->n.matches("[a-f0-9-]{36}\\.zip"));
        return files==null?new File[0]:files;
    }
    // Called on the same serial worker as individual snapshots.
    String clearRuns()throws IOException{
        if(!canExport())return "请先结束长测。";
        for(File f:runs())if(Files.deleteIfExists(f.toPath()))archived--;
        return "已清空长测副本。";
    }
    private void exportRuns(OutputStream stream)throws IOException{
        if(!canExport())throw new IOException();
        try(ZipOutputStream out=new ZipOutputStream(stream)){
            out.setLevel(0);
            for(File file:runs()){
                out.putNextEntry(new ZipEntry(file.getName()));
                Files.copy(file.toPath(),out);
                out.closeEntry();
            }
        }
    }
    private void archive(Snapshot copy){
        enqueue(()->{
            try{
                Files.createDirectories(dir.toPath());
                if(dir.getUsableSpace()<256L*1024*1024)throw new IOException();
                write(new File(journeys,copy.meta.optString("id")+".zip"),copy);
                archived++;
            }catch(IOException ex){synchronized(this){storageError=true;journey="";}}
            finally{synchronized(this){pending--;}}
        });
    }
    private final LongSupplier clock;
    private final Executor disk;
    private final ArrayDeque<Row> recent=new ArrayDeque<>();
    private final ArrayList<JSONObject> prior=new ArrayList<>();
    private long serial;
    private final Map<String,JSONObject> saved=new LinkedHashMap<>();
    private boolean enabled,ready;
    private volatile boolean storageError,restore;
    private final String version;
    TurnLog(File base,LongSupplier clock,String version){this(base,clock,version,Runnable::run,true);}
    TurnLog(File base,LongSupplier clock,String version,Executor disk,boolean enabled){
        dir=new File(base,"diagnostics");rolling=new File(dir,"recent");journeys=new File(dir,ARCHIVE);
        this.clock=clock;this.version=version;this.disk=disk;this.enabled=restore=enabled;
    }
    private void enqueue(Runnable job){
        try{disk.execute(job);}catch(RejectedExecutionException closed){/* Activity was destroyed. */}
    }
    private static JSONObject json(Object... pairs){
        JSONObject obj=new JSONObject();
        try{for(int i=0;i<pairs.length;i+=2)obj.put((String)pairs[i],pairs[i+1]);}
        catch(JSONException e){throw new IllegalArgumentException(e);}
        return obj;
    }
    private static String label(String s){
        return s!=null&&s.matches("wrong|silent|slow|memory|other")?s:"";
    }
    synchronized void stop(){
        enabled=restore=false;journey="";micClient=-1;
        for(Row row:recent)row.erase();
        prior.clear();
        enqueue(this::clearDisk);
    }
    private void clearDisk(){
        File[] files=rolling.listFiles();
        if(files!=null)for(File f:files)if(!f.delete())storageError=true;
    }
    synchronized boolean armed(){return enabled;}
    synchronized void start(){enabled=true;}
    private void discard(String id){
        enqueue(()->{try{Files.deleteIfExists(rollingFile(id).toPath());}catch(IOException e){storageError=true;}});
    }
    private synchronized void failedWrite(){
        storageError=true;
        // A full disk must not turn all 50 requests into permanent heap residents.
        // Keep the newest failed requests available to pin and preserve every text preview.
        int budget=2*MAX_BODY;
        for(Row row:recent){
            if(!row.terminal||row.queued||row.body==null)continue;
            int size=row.body.length+(row.answer==null?0:row.answer.length);
            if(size<=budget){budget-=size;continue;}
            row.body=row.answer=null;
            row.omitted="storage_error";
        }
    }
    private void trim(){
        while(prior.size()+recent.size()>RECENT_LIMIT){
            if(!prior.isEmpty())discard(prior.remove(prior.size()-1).optString("id"));
            else{
                Row row=recent.removeLast();row.finish("已移出回看");row.erase();discard(row.id);
            }
        }
    }
    Row begin(String kind,String route){return begin(kind,route,-1);}
    synchronized Row begin(String kind,String route,int client){
        Row previous=recent.peekFirst();
        Row row=new Row(kind,route,enabled);
        // Only askSpoken returns the microphone's ticket. A typed question or
        // retry next to a dictation is not proof that it came from that mic.
        if(client>=0&&client==micClient&&"提问".equals(kind)&&previous!=null&&previous.terminal
                &&"语音".equals(previous.kind)&&"已转写".equals(previous.stage)&&row.run.equals(previous.run)){
            row.stamp("micSequence",previous.order);
            row.stamp("micToAsk",row.start-previous.start);
        }
        micClient=enabled&&row.order>0&&"语音".equals(kind)?client:-1;
        recent.addFirst(row);trim();
        return row;
    }
    enum WatchChange { LINKED, TIMEOUT, UNLINKED, SUSPENDED, SHARE_ON, SHARE_OFF, SOURCE, CLOCK, READER, POST_RECHECKED }
    enum FrameChoice { NOT_REQUESTED, DISABLED, NO_COPY, LATE, STALE, UNUSABLE, MIC, CACHE, LIVE }
    final class Row implements ReplyTransport.Probe {
        final String run=journey;
        final int order=run.isEmpty()?0:++ordinal;
        private long sequence=++serial;
        final String id=UUID.randomUUID().toString(),kind;
        final long time=System.currentTimeMillis(),start=clock.getAsLong();
        String route,stage="",omitted="",model="",memory="";
        boolean remembered,muted,byAudio;
        private String game="",question="",line="",seen="",context="",mood="";
        private int folds=-1,history=-1;
        private JSONObject usage,watch;
        private Map<String,Integer> speech;
        // Relative times only. Never retain a ticket, waveform or transcript.
        private void stamp(String key,long value){
            if(!capture||terminal||order==0||value<0||value>Integer.MAX_VALUE)return;
            if(speech==null){speech=new HashMap<>();speech.put("schema",1);}
            speech.putIfAbsent(key,(int)value);
        }
        void recorded(long ready,int firstMs,int lastMs){
            synchronized(TurnLog.this){
                if(ready<=0||ready<start)return;
                long open=ready-start,end=ms();
                if(open>end)return;
                stamp("micReady",open);
                stamp("endpoint",end);
                if(firstMs>=0&&open+firstMs<=end)stamp("firstSound",open+firstMs);
                if(lastMs>=0&&open+lastMs<=end)stamp("lastVoice",open+lastMs);
            }
        }
        void partial(){synchronized(TurnLog.this){stamp("partial",ms());}}
        void synthesis(){synchronized(TurnLog.this){stamp("synthesis",ms());}}
        void firstPcm(){synchronized(TurnLog.this){stamp("firstPcm",ms());}}
        void playhead(){synchronized(TurnLog.this){stamp("playhead",ms());}}
        private Performance performance=Performance.AUTO;
        private boolean queued;
        private JSONObject committed;
        private boolean preview(){return capture&&!(game.isEmpty()&&question.isEmpty()&&line.isEmpty()&&seen.isEmpty()&&context.isEmpty());}
        private boolean safe(String value){
            if(!capture||terminal)return false;
            if(SECRET.matcher(value).find()){erase();omitted="sensitive";discard(id);return false;}
            return true;
        }
        void question(String title,String q){
            synchronized(TurnLog.this){
                if(title.length()<=96&&q.length()<=240&&safe(title)&&safe(q)){
                    game=title;question=q;
                }
            }
        }
        void reply(String text,String emotion){reply(text,emotion,Performance.AUTO);}
        void reply(String text,String emotion,Performance act){
            synchronized(TurnLog.this){
                if(safe(text)&&safe(emotion)){line=text;mood=emotion;performance=act;}
            }
        }
        void reply(String text){synchronized(TurnLog.this){if(safe(text))line=text;}}
        void seen(String text){synchronized(TurnLog.this){if(safe(text))seen=text;}}
        @Override public void memory(int count,int pairs,String text){
            synchronized(TurnLog.this){
                if(terminal)return;
                folds=count;history=pairs;
                // The complete model request stays in request.json. Do not send a 128K
                // playthrough through the WebView when opening a small-screen preview.
                if(safe(text))context=text.length()<=8192?text:
                    text.substring(0,4096)+"\n…中间省略，完整上下文在导出记录中…\n"+text.substring(text.length()-4096);
            }
        }
        @Override public void written(){synchronized(TurnLog.this){
            if(speech!=null&&speech.containsKey("micSequence"))stamp("firstUpload",ms());
            schedule();
        }}
        void folded(int count){synchronized(TurnLog.this){folds=count;schedule();}}
        private Snapshot snapshot(String tag){
            byte[] turn=preview()?json("game",game,"question",question,"answer",line,"mood",mood,"seen",seen,
                "context",context,"watch",watch).toString().getBytes(UTF_8):null;
            return new Snapshot(view(tag),body,answer,turn,false);
        }
        // Only the pending write is coalesced. A user pin always takes a separate, immutable snapshot.
        private void schedule(){
            if(queued||!capture||!enabled||!recent.contains(this))return;
            queued=true;
            enqueue(()->{
                Snapshot snap;
                synchronized(TurnLog.this){
                    queued=false;
                    if(!capture||!enabled||!recent.contains(this))return;
                    snap=snapshot("");
                }
                try{
                    write(rollingFile(id),snap);
                    // A finished request can contain several MiB of base64. Keep only
                    // its list entry after the final write, as on a cold start.
                    synchronized(TurnLog.this){
                        if(capture&&!queued&&terminal&&snap.meta.optInt("ended",-1)>=0){
                            erase();net=null;committed=snap.meta;
                        }
                    }
                }
                catch(Exception e){failedWrite();}
            });
        }
        void delivery(boolean silent,boolean heard){
            synchronized(TurnLog.this){if(!terminal){muted=silent;byAudio=heard;}}
        }
        void cut(){
            synchronized(TurnLog.this){
                finish(audio>=0?"播放已打断":muted?"已停止字幕":offered>=0?"起声前取消":"主动取消");
            }
        }
        int frames,prepared=-1,offered=-1,shown=-1,audio=-1,ended=-1,gaps=-1;
        boolean capture,terminal;
        ReplyTransport net;
        byte[] body,answer;
        Row(String kind,String route,boolean capture){this.kind=kind;this.route=route;this.capture=capture;if(order>0)pending++;}
        private int ms(){return (int)Math.min(Integer.MAX_VALUE,clock.getAsLong()-start);}
        void erase(){performance=Performance.AUTO;capture=false;body=null;answer=null;usage=null;watch=null;speech=null;committed=null;game=question=line=seen=context=mood="";}
        void attach(ReplyTransport transport,String path){
            synchronized(TurnLog.this){net=transport;net.probe=this;route=path;}
        }
        // Filtered candidates at the time of selection, distinct from
        // request.json (sent), answer.json (returned), turn.json (shown).
        // Never include frames, visual notes, identities or raw player data.
        void selection(long at,String intent,String trigger,int pulse,boolean recalled,
                       long dmAt,String dm,long supportAt,String support,long postAt,String post,String around,
                       boolean playing,FrameChoice choice,long age,WatchChange... changes){
            synchronized(TurnLog.this){
                if(!capture||terminal||!video||!armed()||at<0)return;
                JSONObject data=json("schema",1,"positionMs",at,"intent",intent,"trigger",trigger,
                    "pulse",pulse,"recalled",recalled,"playing",playing,"frameChoice",choice.name());
                try{
                    if(changes.length>0){
                        JSONArray history=new JSONArray();
                        for(WatchChange change:changes)history.put(change.name());
                        data.put("changes",history);
                    }
                    if((choice==FrameChoice.LIVE||choice==FrameChoice.CACHE||choice==FrameChoice.MIC)
                            &&age>=0&&age<=120000)data.put("frameAgeMs",age);
                    if(net!=null&&net.imagePosition>=0){
                        data.put("imagePositionMs",net.imagePosition);
                        if(net.previousPosition>=0)data.put("previousPositionMs",net.previousPosition);
                    }
                    if(!dm.isEmpty())data.put("bullet",new JSONArray().put(dmAt).put(dm));
                    if(!support.isEmpty())data.put("support",new JSONArray().put(supportAt).put(support));
                    if(!post.isEmpty())data.put("comment",new JSONArray().put(postAt).put(post));
                    if(!around.isEmpty())data.put("neighbors",new JSONArray(around));
                    String text=data.toString();
                    if(text.length()<=4096&&safe(text))watch=data;
                }catch(JSONException invalid){ /* A diagnostic must never interrupt playback. */ }
            }
        }
        private boolean video,redactedNotes;
        void attachVideo(ReplyTransport transport){
            synchronized(TurnLog.this){video=true;attach(transport,"视频");}
        }
        void source(String path){synchronized(TurnLog.this){route=path;}}
        @Override public void prepared(byte[] bytes,int count,String model,String notes){
            boolean keep,strip;
            synchronized(TurnLog.this){
                if(terminal)return;
                frames=count;this.model=model;prepared=ms();stage="";
                keep=capture&&armed();strip=video&&(count>0||!notes.isEmpty());
            }
            if(!keep)return;
            String skip=bytes.length>MAX_BODY?"too_large":SECRET.matcher(new String(bytes,UTF_8)).find()?"sensitive":"";
            byte[] stored=bytes;
            if(strip&&skip.isEmpty()){
                stored=videoText(bytes,notes);
                skip=count>0?"video_frames":"video_notes";
            }
            synchronized(TurnLog.this){
                if(!capture||!armed()||terminal)return;
                omitted=skip;
                redactedNotes=strip&&!notes.isEmpty()&&skip.startsWith("video_");
                if("sensitive".equals(skip)){erase();discard(id);return;}
                body="too_large".equals(skip)?null:stored;
            }
        }
        @Override public void answered(String raw){
            synchronized(TurnLog.this){if(!capture||!armed()||terminal)return;}
            try{
                JSONObject response=new JSONObject(raw);
                JSONObject reported=response.optJSONObject("usage"),counts=new JSONObject();
                // Keep measured counts even if an oversized request could not be pinned.
                // Never copy provider extensions, coerced strings or per-token metadata.
                if(reported!=null)for(String key:new String[]{"prompt_tokens","completion_tokens","total_tokens"}){
                    Object value=reported.opt(key);
                    if(!(value instanceof Integer||value instanceof Long))continue;
                    long n=((Number)value).longValue();
                    if(n>=0&&n<=Integer.MAX_VALUE)counts.put(key,(int)n);
                }
                synchronized(TurnLog.this){
                    if(!capture||!armed()||terminal)return;
                    if(counts.length()>0){
                        if(usage!=null){
                            for(String key:new String[]{"prompt_tokens","completion_tokens","total_tokens"})
                                if(usage.has(key))counts.put(key,counts.optLong(key,0)+usage.getLong(key));
                        }
                        usage=counts;
                    }
                    if(body==null)return;
                }
                JSONObject c=response.getJSONArray("choices").getJSONObject(0);
                if(c.getJSONObject("message").has("tool_calls"))return;
                Object text=c.getJSONObject("message").opt("content");
                String finish=c.optString("finish_reason","");
                if(!(text instanceof String)||SECRET.matcher((String)text).find())return;
                if(video){
                    // Never persist an observation, even on a silent turn or
                    // when the provider adds unrecognised fields.
                    JSONObject rawTurn=((String)text).trim().startsWith("{")?new JSONObject((String)text):
                        new JSONObject().put("line",text);
                    JSONObject spoken=new JSONObject();
                    for(String key:new String[]{"mood","line","cue","intensity","beats","routine"})
                        if(rawTurn.has(key))spoken.put(key,rawTurn.get(key));
                    text=spoken.toString();
                }
                byte[] data=json("content",text,"finish_reason",finish.matches("[a-z_]{1,32}")?finish:"other").toString().getBytes(UTF_8);
                synchronized(TurnLog.this){if(body!=null&&armed()&&!terminal)answer=data;}
            }catch(JSONException ignored){/* A malformed envelope never becomes a raw dump. */}
        }
        void screenMemory(String reason){synchronized(TurnLog.this){memory=reason;}}
        // The journal runs on another queue. A late receipt must never
        // reopen a finalized row or overwrite its frozen request.
        void savedWhileWatching(){synchronized(TurnLog.this){if(!terminal)remembered();}}
        void remembered(){synchronized(TurnLog.this){remembered=true;schedule();}}
        void mark(String state){
            synchronized(TurnLog.this){
                if(terminal)return;
                stage=state;
                if("待显示".equals(state))offered=ms();
                if("已显示".equals(state)){shown=ms();if(audio>=0)stage="已起声";}
                if("已起声".equals(state))audio=ms();
                if(offered>=0)schedule();
            }
        }
        void finish(String state){
            synchronized(TurnLog.this){
                if(terminal)return;
                if(state!=null)stage=state;
                terminal=true;
                ended=ms();
                // A synchronous executor may release the rolling body inside schedule().
                Snapshot copy=order>0&&enabled?snapshot(""):null;
                schedule();
                if(order>0){
                    if(copy!=null)archive(copy);
                    else pending--;
                }
            }
        }
        void interrupted(String why){
            synchronized(TurnLog.this){
                finish(shown>=0||audio>=0?null:offered>=0?"字幕未确认":why);
            }
        }
        void confirmed(){
            synchronized(TurnLog.this){
                if(muted)finish("已显示字幕");
                else if(gaps>=0)finish(gaps>0?"播放卡顿":"已播完");
            }
        }
        void playback(int count){
            synchronized(TurnLog.this){
                if(terminal)return;
                gaps=count;
                if(shown>=0||offered<0)confirmed();
            }
        }
        JSONObject view(String tag){
            ReplyTransport t=net;
            String now=stage.isEmpty()?(t==null?"准备":t.phase):stage;
            int elapsed=ended>=0?ended:audio>=0?audio:shown>=0?shown:ms();
            return json("schema",1,"journey",run,"sequence",order,"rollingOrder",sequence,"version",version,"id",id,"time",time,"label",tag,"kind",kind,"stage",now,
                "route",route,"screenMemory",memory,"remembered",remembered,"muted",muted,"byAudio",byAudio,"ms",elapsed,"status",t==null?0:t.status,"frames",frames,"shown",shown,"audio",audio,
                "preview",preview(),"history",history,"folds",folds,"full",body!=null,"omitted",omitted,"redactedNotes",redactedNotes,"hasAnswer",answer!=null,"ended",ended,"offered",offered,
                "prepared",prepared,"gaps",gaps,"model",model,"usage",usage,"speech",speech==null?null:new JSONObject(speech),
                "modelCalls",t==null?0:t.modelCalls,"tools",t==null?null:new JSONArray(t.tools()),
                "connected",t==null?-1:t.connected,"sent",t==null?-1:t.sent,"headers",t==null?-1:t.headers,
                "received",t==null?-1:t.received,"retrySeconds",t==null?0:t.retrySeconds,"reconnected",t!=null&&t.reconnected,
                "retriedEmpty",t!=null&&t.retriedEmpty,"retriedStatus",t==null?0:t.retriedStatus,"projection",t==null?"":t.projection,
                "requestedCue",performance.cue,"intensity",performance.intensity,"beats",performance.beats,"routine",performance.routine);
        }
    }

    String list(){return summary().toString();}
    private synchronized JSONObject summary(){
        boolean on=armed();
        JSONArray rows=new JSONArray(),pins=new JSONArray();
        for(Row r:recent)rows.put(r.committed==null?r.view(""):r.committed);
        for(JSONObject meta:prior)rows.put(meta);
        ArrayList<JSONObject> sorted=new ArrayList<>(saved.values());
        sorted.sort((a,b)->Long.compare(b.optLong("time"),a.optLong("time")));
        for(JSONObject p:sorted)pins.put(p);
        return json("enabled",on,"recording",!journey.isEmpty(),"archived",archived,"runPending",pending,"storageError",storageError,
                "recent",rows,"saved",pins,"ready",ready);
    }

    static final class Snapshot {
        final JSONObject meta;
        final byte[] body,answer,turn;
        final boolean archived;
        Snapshot(JSONObject meta,byte[] body,byte[] answer,byte[] turn,boolean archived){
            this.meta=meta;this.body=body;this.answer=answer;this.turn=turn;this.archived=archived;
        }
    }
    private static Snapshot fromDisk(JSONObject meta,String tag){
        try{
            JSONObject m=new JSONObject(meta.toString()).put("label",label(tag));
            return new Snapshot(m,null,null,null,true);
        }catch(JSONException ignored){return null;}
    }
    synchronized Snapshot freeze(String id,String tag){
        for(Row row:recent)if(row.id.equals(id))
            return row.committed==null?row.snapshot(label(tag)):fromDisk(row.committed,tag);
        for(JSONObject old:prior)if(old.optString("id").equals(id))return fromDisk(old,tag);
        return null;
    }
    synchronized boolean known(String id){return saved.containsKey(id);}
    // The methods below run serially on the diagnostic worker. No disk I/O on a game or UI thread.
    private File file(String id){
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException();
        return new File(dir,id+".zip");
    }
    private File rollingFile(String id){return new File(rolling,file(id).getName());}
    void load(){
        int count=runs().length;
        List<JSONObject> pins=loadDirectory(dir);
        List<JSONObject> history=restore?loadDirectory(rolling):new ArrayList<>();
        if(!restore)clearDisk();
        // Millisecond timestamps can tie. Older archives have only the wall clock.
        history.sort((a,b)->{
            int cmp=Long.compare(b.optLong("rollingOrder"),a.optLong("rollingOrder"));
            return cmp!=0?cmp:Long.compare(b.optLong("time"),a.optLong("time"));
        });
        synchronized(this){
            archived=count;
            for(JSONObject pin:pins)saved.put(pin.optString("id"),pin);
            // Publish only sorted entries. A stop during startup invalidates the
            // entire old index even if the user has since turned recording on again.
            if(restore)prior.addAll(history);
            if(!prior.isEmpty()){
                serial=prior.get(0).optLong("rollingOrder");
                // A player may already have asked something during the initial disk scan.
                for(Iterator<Row> it=recent.descendingIterator();it.hasNext();)it.next().sequence=++serial;
            }
            trim();ready=true;
        }
    }
    private List<JSONObject> loadDirectory(File folder){
        List<JSONObject> result=new ArrayList<>();
        File[] files=folder.listFiles();
        if(files==null)return result;
        for(File f:files){
            String name=f.getName();
            if(name.matches("pin-[0-9]+\\.tmp")){f.delete();continue;}
            if(!name.matches("[a-f0-9-]{36}\\.zip"))continue;
            try(ZipFile z=new ZipFile(f)){
                JSONObject meta=new JSONObject(new String(read(z,"meta.json",8192),UTF_8));
                String id=meta.getString("id");
                if(name.equals(id+".zip"))result.add(meta);
            }catch(Exception ignored){storageError=true;}
        }
        return result;
    }
    private Snapshot obtain(File source,JSONObject m)throws Exception{
        try(ZipFile z=new ZipFile(source)){
            return new Snapshot(m,m.optBoolean("full")?read(z,"request.json",MAX_BODY):null,
                m.optBoolean("hasAnswer")?read(z,"answer.json",512*1024):null,
                m.optBoolean("preview")?read(z,"turn.json",256*1024):null,false);
        }
    }
    JSONObject preview(String id,boolean pin)throws Exception{
        byte[] text=null,packet=null;
        if(pin&&!known(id))return null;
        Snapshot snap=pin?null:freeze(id,"");
        if(!pin&&snap==null)return null;
        JSONObject meta=pin?null:snap.meta;
        if(!pin&&!snap.archived){text=snap.turn;packet=snap.body;}
        else try(ZipFile zip=new ZipFile(pin?file(id):rollingFile(id))){
            if(zip.getEntry("turn.json")!=null)text=read(zip,"turn.json",256*1024);
            if(meta==null)meta=new JSONObject(new String(read(zip,"meta.json",8192),UTF_8));
            if("视频".equals(meta.optString("route"))&&zip.getEntry("request.json")!=null)
                packet=read(zip,"request.json",MAX_BODY);
        }
        if(text==null)return null;
        JSONObject view=new JSONObject(new String(text,UTF_8));
        view.remove("watch"); // Candidates are not claims about what the model received.
        if("视频".equals(meta.optString("route"))&&packet!=null){
            String card=watchPreview(packet,meta.optInt("frames",0));
            if(!card.isEmpty())view.put("context",card);
        }
        return view;
    }

    // Use the actual last request, including older records. Never forward a
    // whole prompt, prior chats, a frame or the private observation to the UI.
    private static final String RUNTIME_SCENE="[Context]\n- system:airi-runtime-prompt: ";
    private static final String OLD_SCENE="【上屏及记忆，仅作资料】\n";
    private static final Pattern AIRI_PREFIX=Pattern.compile("^\\[\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d\\]\\s*"
        +"(?:\\[Notice from 掌机上屏, not a message from the owner\\.\\]\\s*)?");
    private static String watchPreview(byte[] packet,int frames){
        try{
            JSONArray all=new JSONObject(new String(packet,UTF_8)).getJSONArray("messages");
            JSONObject last=all.getJSONObject(all.length()-1);
            if(!"user".equals(last.optString("role")))return "";
            Object body=last.get("content");
            String raw=body instanceof String?(String)body:"";
            if(body instanceof JSONArray){
                JSONArray parts=(JSONArray)body;
                StringBuilder text=new StringBuilder();
                for(int i=0;i<parts.length();i++){
                    JSONObject part=parts.getJSONObject(i);
                    if("text".equals(part.optString("type")))text.append(part.getString("text"));
                }
                raw=text.toString();
            }
            raw=AIRI_PREFIX.matcher(raw).replaceFirst("");
            if(SECRET.matcher(raw).find())return "";
            StringBuilder out=new StringBuilder(frames==0?"这一句没带画面":frames==1?"带了当时的画面":"带了前后两张画面");
            // The scene is one JSON line. Player text and following web excerpts
            // must never be scanned as legacy quotes, even if the scene is invalid.
            int marker=raw.indexOf(RUNTIME_SCENE);
            if(marker!=raw.lastIndexOf(RUNTIME_SCENE))return "";
            if(marker>=0||raw.startsWith(OLD_SCENE)){
                int start=marker>=0?marker+RUNTIME_SCENE.length():OLD_SCENE.length();
                int end=raw.indexOf('\n',start);
                String scene=raw.substring(start,end<0?raw.length():end);
                if(scene.length()>65536)return "";
                JSONObject watch=new JSONObject(scene).optJSONObject("一起看");
                if(watch!=null)for(String key:new String[]{"此刻弹幕","同期弹幕","评论","无时间戳评论（仅供讨论）","投稿"}){
                    if(!(watch.opt(key) instanceof String))continue;
                    String value=watch.getString(key);
                    if(!value.isEmpty()&&value.length()<=2048&&!SECRET.matcher(value).find())
                        out.append('\n').append(key).append("  ").append(JSONObject.quote(value));
                }
                return out.toString();
            }
            if(raw.length()>16384)return "";
            for(String line:raw.split("\n")){
                int eq=line.indexOf('=');
                if(eq<1||eq>85||line.length()>2048)continue;
                String key=line.substring(0,eq);
                if(key.matches("(?:早先 [0-9]{2,4}:[0-9]{2} )?(?:观众弹幕|邻近另一条弹幕|原句附近的弹幕（[^）]+）|到点评论|这几秒里接同一个话头的其他弹幕|投稿下有一条相关评论（[^）]+）|分区|当前分集|投稿简介（[^）]+）|投稿标签（[^）]+）|屏上字幕)")){
                    String quote=line.substring(eq+1);
                    if(!quote.startsWith("\"")&&!quote.startsWith("["))continue;
                    out.append('\n').append(key).append("  ").append(quote);
                    if(out.length()>=2000)break;
                }
            }
            return out.toString();
        }catch(JSONException malformed){return "";}
    }
    private static byte[] read(ZipFile zip,String key,int limit)throws IOException{
        ZipEntry entry=zip.getEntry(key);
        if(entry==null||entry.getSize()<0||entry.getSize()>limit)throw new IOException();
        byte[] data=new byte[(int)entry.getSize()];
        try(DataInputStream in=new DataInputStream(zip.getInputStream(entry))){in.readFully(data);}
        return data;
    }
    private static void add(ZipOutputStream zip,String name,byte[] data)throws IOException{
        if(data==null)return;
        zip.putNextEntry(new ZipEntry(name));zip.write(data);zip.closeEntry();
    }
    String save(Snapshot copy)throws Exception{
        if(copy==null)return "这句已移出最近记录。";
        String id=copy.meta.getString("id");
        synchronized(this){
            if(known(id)&&saved.get(id).optBoolean("full")&&!copy.meta.optBoolean("full"))return "已保留之前存好的上下文。";
            if(!known(id)&&saved.size()>=5)return "已存满五条，删一条再试。";
        }
        if(copy.archived)copy=obtain(rollingFile(id),copy.meta);
        write(file(id),copy);
        synchronized(this){saved.put(id,copy.meta);}
        return copy.body==null&&copy.turn==null?"已保存这句的阶段和耗时。":"这句已经标记好了。";
    }
    private void write(File target,Snapshot copy)throws IOException{
        File folder=target.getParentFile();
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException();
        File tmp=File.createTempFile("pin-",".tmp",folder);
        try{
            try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))){
                zip.setLevel(1);
                add(zip,"meta.json",copy.meta.toString().getBytes(UTF_8));
                add(zip,"request.json",copy.body);
                add(zip,"answer.json",copy.answer);
                add(zip,"turn.json",copy.turn);
            }
            Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{tmp.delete();}
    }
    String relabel(String id,String tag)throws Exception{
        if(!known(id))return "找不到这条记录。";
        JSONObject m;
        synchronized(this){m=new JSONObject(saved.get(id).toString()).put("label",label(tag));}
        save(obtain(file(id),m));return "标记已更新。";
    }
    String delete(String id)throws IOException{
        if(!known(id))return "找不到这条记录。";
        Files.deleteIfExists(file(id).toPath());
        synchronized(this){
            saved.remove(id);
            prior.removeIf(m->id.equals(m.optString("id")));
            discard(id);
            for(Row r:recent)if(id.equals(r.id))r.erase();
        }
        return "这条记录删掉了。";
    }
    void export(String id,OutputStream stream)throws IOException{
        if(ARCHIVE.equals(id)){exportRuns(stream);return;}
        if(!known(id)||stream==null)throw new IOException();
        Files.copy(file(id).toPath(),stream);
    }
}
