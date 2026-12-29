package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Exercise the production recorder and read back the bytes a user exports. */
public final class JournalCheck {
    private final Path base;
    private final Queue<Runnable> writes=new ArrayDeque<>();
    private long now=100;
    private TurnLog log;

    private JournalCheck(Path base){this.base=base;restart(true);}
    private void flush(){while(!writes.isEmpty())writes.remove().run();}
    private void restart(boolean enabled){
        flush();
        log=new TurnLog(base.toFile(),()->now,"synthetic",writes::add,enabled);
        log.load();
        flush();
    }
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private JSONObject state(){return new JSONObject(log.list());}
    private void start(){
        log.beginRun();
        check(state().getBoolean("recording"),"start");
    }
    private TurnLog.Row sample(String game,int n){
        boolean aside=n%2==0;
        var row=log.begin(aside?"旁观":"提问",aside?"看屏":"对话");
        var transport=new ReplyTransport(aside,false);
        row.attach(transport,aside?"看屏":"对话");
        transport.projection="AIRI";
        row.question(game,aside?"":"轮到谁了？");
        row.memory(n/5,n,"前情 "+n);
        byte[] body=new JSONObject().put("game",game).put("turn",n)
            .put("messages",new org.json.JSONArray().put(new JSONObject().put("role","user").put("content","测试 "+n)))
            .toString().getBytes(UTF_8);
        row.prepared(body,aside?1:0,"synthetic");
        row.written();
        now+=20;
        transport.status=200;
        row.answered("{\"choices\":[{\"message\":{\"content\":\"回答 "+n+"\"},\"finish_reason\":\"stop\"}]}");
        row.seen("画面 "+n);
        return row;
    }
    private void offer(TurnLog.Row row){row.reply("轮到我啦。","倾听",Performance.parse(new JSONObject().put("cue",1),"轮到我啦。","倾听"));row.mark("待显示");now+=50;}
    private void confirm(TurnLog.Row row,boolean muted,boolean audio,boolean remember){
        row.delivery(muted,audio);
        row.mark("已显示");
        if(remember)row.remembered();
        row.confirmed();
    }

    private static Map<String,byte[]> unzip(byte[] bytes)throws IOException{
        Map<String,byte[]> files=new LinkedHashMap<>();
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes))){
            for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                String name=e.getName();
                check(!name.contains("/")&&!name.contains("\\")&&!name.contains(".."),"unsafe path");
                check(files.put(name,zip.readAllBytes())==null,"duplicate entry");
            }
        }
        return files;
    }
    private record Turn(JSONObject meta,Map<String,byte[]> files){
        JSONObject json(String key){return new JSONObject(new String(files.get(key+".json"),UTF_8));}
        String id(){return meta.getString("id");}
    }
    private List<Turn> export(int expected)throws Exception{
        log.endRun();
        flush();
        check(log.canExport()&&state().getInt("runPending")==0,"not ready after last row");
        check(!state().getBoolean("storageError"),"disk error");
        Path file=base.resolve("journey.zip");
        try(OutputStream stream=Files.newOutputStream(file)){log.export(TurnLog.ARCHIVE,stream);}
        List<Turn> rows=new ArrayList<>();
        for(var entry:unzip(Files.readAllBytes(file)).entrySet()){
            var files=unzip(entry.getValue());
            var t=new Turn(new JSONObject(new String(files.get("meta.json"),UTF_8)),files);
            check(entry.getKey().equals(t.id()+".zip"),"crossed ids");
            check(t.meta.getInt("ended")>=0,"unfinished row");
            rows.add(t);
        }
        check(rows.size()==expected,"expected "+expected+" got "+rows.size());
        rows.sort(Comparator.comparingInt(t->t.meta.getInt("sequence")));
        return rows;
    }
    private Turn only()throws Exception{return export(1).get(0);}
    private void marathon(int test)throws Exception{
        String game=List.of("沙漠拉力","海湾钓手","纸窗物语").get(test);
        int size=96+test*48;
        start();
        for(int i=1;i<=size;i++){
            var row=sample(game,i);
            if(i%7==0)row.finish("主动安静");
            else if(i%5==0)row.cut();
            else{
                offer(row);
                confirm(row,i%2==0,false,true);
                if(i%2!=0){row.mark("已起声");now+=300;row.playback(0);}
            }
            now+=31_500L;
            if(i%List.of(1,11,60).get(test)==0)flush();
        }
        var turns=export(size);
        String run=turns.get(0).meta.getString("journey");
        check(!run.isEmpty()&&state().getJSONArray("recent").length()==50,"rolling cap");
        for(int i=1;i<=size;i++){
            var t=turns.get(i-1);
            check(t.meta.getInt("sequence")==i&&t.meta.getString("journey").equals(run),"sequence");
            check(t.json("request").getInt("turn")==i&&t.json("turn").getString("game").equals(game),"request");
            check(t.json("turn").getString("context").equals("前情 "+i),"wrong context");
            check(t.json("answer").getString("content").equals("回答 "+i),"wrong response");
            check(t.meta.getString("projection").equals("AIRI")&&t.meta.getInt("requestedCue")== (i%7!=0&&i%5!=0?1:0),"missing direction "+i);
            check(t.meta.getBoolean("remembered")== (i%7!=0&&i%5!=0),"memory receipt "+i);
        }
    }
    private void window(List<String> ids)throws Exception{
        var rows=state().getJSONArray("recent");
        check(rows.length()==50,"expected 50 recent turns");
        for(int i=0;i<50;i++){
            var meta=rows.getJSONObject(i);
            check(meta.getString("id").equals(ids.get(ids.size()-1-i)),"rolling order "+i);
            check(meta.getBoolean("preview")&&meta.getBoolean("full"),"lost body at "+i);
        }
        try(var files=Files.list(base.resolve("diagnostics/recent"))){
            check(files.count()==50,"rolling files not trimmed");
        }
        if(ids.size()>50)check(log.preview(ids.get(0),false)==null,"evicted preview visible");
        check(!state().getBoolean("storageError"),"unexpected write error");
    }
    private void rolling(int test)throws Exception{
        var ids=new ArrayList<String>();
        String game="水巷";
        if(test==2){
            // More distinct image-bearing requests than fit in the test JVM's heap.
            // The inline executor also exercises final-write vs. archive ordering.
            log=new TurnLog(base.toFile(),()->now,"synthetic");
            log.load();
            String payload="Q".repeat(1536*1024);
            long bytes=0,start=System.nanoTime();
            for(int i=1;i<=51;i++){
                if(i==51)start();
                var row=log.begin("提问","看屏");
                row.question(game,"哪座桥？");
                byte[] body=("{\"turn\":"+i+",\"image_url\":\"data:image/jpeg;base64,"+payload+"\"}").getBytes(UTF_8);
                row.prepared(body,1,"synthetic");bytes+=body.length;
                row.finish("已显示字幕");ids.add(row.id);
            }
            long elapsed=System.nanoTime()-start;
            window(ids);
            int size=log.list().getBytes(UTF_8).length;
            check(size<128*1024,"payload in list");
            check(only().json("request").getInt("turn")==51,"archive lost final image");
            log.save(log.freeze(ids.get(1),"slow"));
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            log.export(ids.get(1),out);
            String body=new String(unzip(out.toByteArray()).get("request.json"),UTF_8);
            check(new JSONObject(body).getString("image_url").endsWith(payload),"oldest image not recoverable");
            long cold=System.nanoTime();restart(true);cold=System.nanoTime()-cold;
            window(ids);
            System.out.printf(Locale.ROOT,"rolling input_bytes=%d heap_max=%d list_bytes=%d write_ms=%.1f reload_ms=%.1f%n",
                bytes,Runtime.getRuntime().maxMemory(),size,elapsed/1e6,cold/1e6);
            return;
        }
        start();
        for(int i=1;i<=50;i++){
            var row=sample(game,i);
            row.finish("完成");ids.add(row.id);
            if(i%9==0)flush();
        }
        flush();window(ids);
        if(test==0){
            for(int i=0;i<6;i++)log.save(log.freeze(ids.get(i),"wrong"));
            check(state().getJSONArray("saved").length()==5&&!log.known(ids.get(5)),"pin cap changed");
        }else{
            log.endRun();
            restart(true);window(ids);
            log.save(log.freeze(ids.get(0),"memory"));
            // Allow a new question before the startup scan runs on the disk worker.
            log=new TurnLog(base.toFile(),()->now,"synthetic",writes::add,true);
            writes.add(log::load);
        }
        var latest=sample(game,51);latest.finish("完成");ids.add(latest.id);
        flush();window(ids);
        restart(true);window(ids);
        check(log.preview(ids.get(1),false).getString("seen").equals("画面 2"),"wrong oldest preview");
        check(log.preview(ids.get(0),true).getString("seen").equals("画面 1"),"pin evicted with recent");
        log.relabel(ids.get(0),"slow");
        check(log.known(ids.get(0))&&log.freeze(ids.get(0),"")==null,"pin revived evicted row");
        var first=export(test==0?51:50).get(0);
        check(first.id().equals(ids.get(0))&&first.meta.getString("label").isEmpty(),"archive inherited pin label");
        log.clearRuns();restart(true);window(ids);
        check(!log.canExport()&&log.known(ids.get(0)),"independent archive deletion");
    }
    private void recovery(int test)throws Exception{
        if(test==0){
            var old=sample("木桥",1);old.finish("完成");flush();
            log.save(log.freeze(old.id,"slow"));
            // The settings switch can run before the startup job reaches the disk.
            log=new TurnLog(base.toFile(),()->now,"synthetic",writes::add,true);
            writes.add(log::load);
            log.stop();log.start();
            flush();
            check(state().getJSONArray("recent").isEmpty(),"revived a cleared index");
            check(log.preview(old.id,true)!=null&&log.freeze(old.id,"")==null,"pin or draft after reset");
        }else if(test==1){
            // 0.3.16 has no rollingOrder, journey or usage fields. Its compressed
            // request is separate from both the list and the single-turn preview.
            Path recent=Files.createDirectories(base.resolve("diagnostics/recent"));
            var ids=new ArrayList<String>();
            String pixels="data:image/jpeg;base64,"+"Z".repeat(128*1024);
            var expected=new HashMap<String,Map<String,byte[]>>();
            for(int i=1;i<=8;i++){
                String id=UUID.randomUUID().toString();ids.add(id);
                var meta=new JSONObject().put("schema",1).put("version","0.3.16").put("id",id).put("time",i)
                    .put("label","").put("kind","提问").put("stage","已显示字幕")
                    .put("frames",1).put("full",true).put("hasAnswer",true).put("preview",true);
                var files=Map.of("request.json",new JSONObject().put("turn",i).put("image_url",pixels).toString().getBytes(UTF_8),
                    "answer.json",new JSONObject().put("content","回复 "+i).toString().getBytes(UTF_8),
                    "turn.json",new JSONObject().put("game","旧港").put("answer","回复 "+i).toString().getBytes(UTF_8));
                expected.put(id,files);
                try(var zip=new ZipOutputStream(Files.newOutputStream(recent.resolve(id+".zip")))){
                    zip.putNextEntry(new ZipEntry("meta.json"));zip.write(meta.toString().getBytes(UTF_8));zip.closeEntry();
                    for(var file:files.entrySet()){
                        zip.putNextEntry(new ZipEntry(file.getKey()));zip.write(file.getValue());zip.closeEntry();
                    }
                }
            }
            restart(true);
            check(state().getJSONArray("recent").getJSONObject(0).getString("id").equals(ids.get(7)),"legacy order");
            for(String id:ids.subList(0,5)){
                log.save(log.freeze(id,"silent"));
                log.relabel(id,"wrong");log.relabel(id,"memory");
            }
            for(int n=9;n<=51;n++){
                var row=sample("旧港",n);ids.add(row.id);row.finish("完成");
            }
            restart(true);window(ids);
            check(!log.list().contains("data:image/"),"image in WebView list");
            for(String id:ids.subList(0,5)){
                check(!log.preview(id,true).toString().contains("data:image/"),"image in text preview");
                var out=new ByteArrayOutputStream();log.export(id,out);
                var actual=unzip(out.toByteArray());
                check(new JSONObject(new String(actual.get("meta.json"),UTF_8)).getString("label").equals("memory"),"lost tag");
                for(var file:expected.get(id).entrySet())
                    check(Arrays.equals(file.getValue(),actual.get(file.getKey())),"legacy payload changed");
            }
        }else{
            // A non-directory at the destination simulates persistent write failure
            // without filling the real drive. Keep 50 text previews under the heap cap.
            Files.createFile(Files.createDirectories(base.resolve("diagnostics")).resolve("recent"));
            String first="",last="";
            for(int i=1;i<=51;i++){
                var row=log.begin("提问","看屏");
                row.question("渡船","船票 "+i);
                row.prepared(new byte[1536*1024],1,"synthetic");
                row.finish("已显示字幕");flush();
                if(i==2)first=row.id;
                last=row.id;
            }
            check(state().getBoolean("storageError")&&state().getJSONArray("recent").length()==50,"unreported failure");
            check(log.preview(first,false).getString("question").equals("船票 2"),"text preview lost on I/O failure");
            log.save(log.freeze(last,"other"));
            check(state().getJSONArray("saved").getJSONObject(0).getBoolean("full"),"latest image unavailable to pin");
        }
    }
    private void usage(int test)throws Exception{
        start();
        var row=log.begin("提问","对话");
        byte[] request=test==2?new byte[6*1024*1024+1]:"{\"messages\":[{}]}".getBytes(UTF_8);
        row.prepared(request,0,"synthetic");
        var counts=new JSONObject().put("provider_secret","EXTRA_MARKER")
            .put("prompt_tokens_details",new JSONObject().put("cached_tokens",777))
            .put("prompt_tokens",262144).put("completion_tokens",0).put("total_tokens",262144);
        if(test==1)counts.put("prompt_tokens","262144").put("completion_tokens",-1).put("total_tokens",5.5);
        if(test==2)counts.put("completion_tokens",true).put("total_tokens",2147483648L);
        var response=new JSONObject().put("usage",counts).append("choices",
            new JSONObject().put("message",new JSONObject().put("content","到啦。")));
        if(test==0){
            var transport=new ReplyTransport(false,false);
            row.attach(transport,"AIRI");
            transport.modelCalls=3;
            transport.tool("recall");
            transport.tool("read");
            row.answered("{\"usage\":{\"prompt_tokens\":29,\"total_tokens\":33},\"choices\":[{\"message\":{\"tool_calls\":[{}]}}]}");
            row.answered("{\"usage\":{\"prompt_tokens\":50,\"total_tokens\":50},\"choices\":[{\"message\":{\"content\":\"{}\"}}]}");
        }
        row.answered(response.toString());
        row.finish("结束");
        var turn=only();
        check(!turn.meta.toString().contains("EXTRA_MARKER"),"provider data leaked");
        if(test==0){
            check(turn.meta.getJSONObject("usage").toMap().equals(Map.of(
                "prompt_tokens",262223,"completion_tokens",0,"total_tokens",262227)),"wrong counters");
            check(turn.meta.getInt("modelCalls")==3&&turn.meta.getJSONArray("tools").toList().equals(List.of("recall","read")),
                "multi-step log lost model count or tool order");
            check(!turn.json("answer").toString().contains("EXTRA_MARKER"),"raw usage copied");
            restart(true);
            check(state().getJSONArray("recent").getJSONObject(0).getJSONObject("usage")
                .getInt("completion_tokens")==0,"lost real zero after restart");
        }else if(test==1){
            check(!turn.meta.has("usage")&&turn.meta.getBoolean("hasAnswer"),"coerced invalid usage or lost answer");
        }else{
            check(turn.meta.getJSONObject("usage").toMap().equals(Map.of("prompt_tokens",262144)),"partial counters");
            check("too_large".equals(turn.meta.getString("omitted"))&&!turn.meta.getBoolean("full")
                &&!turn.meta.getBoolean("hasAnswer"),"oversized body retained");
        }
    }
    private void snapshot(int test)throws Exception{
        start();var row=sample("墨水",1);
        if(test==0){
            String text="开头"+"雨".repeat(131072)+"结尾";
            row.memory(44,50,text);
            row.prepared(new JSONObject().put("context",text).toString().getBytes(UTF_8),1,"synthetic");
            row.finish("已读");
            var t=only();
            check(t.json("request").getString("context").equals(text),"truncated request");
            String shown=t.json("turn").getString("context");
            check(shown.length()<8300&&shown.startsWith("开头")&&shown.endsWith("结尾"),"unbounded preview");
        }else if(test==1){
            row.reply("早先");var pin=log.freeze(row.id,"memory");
            row.reply("后来");row.finish("已读");log.save(pin);
            check(log.preview(row.id,true).getString("answer").equals("早先"),"mutable pin");
            check(only().json("turn").getString("answer").equals("后来"),"stale terminal text");
        }else{
            row.finish("完结");
            row.seen("迟到");row.memory(100,100,"迟到");row.playback(5);
            var result=only();
            check(result.json("turn").getString("seen").equals("画面 1")&&result.meta.getInt("gaps")==-1,"late update");
        }
    }
    private void archive(int test)throws Exception{
        start();
        if(test==0){
            var row=log.begin("旁观","看屏");
            row.question("钟楼","");row.finish("无共享");
            var turn=only();
            check(turn.files.keySet().equals(Set.of("meta.json","turn.json")),"missing title or invented network data");
            check(turn.json("turn").getString("game").equals("钟楼"),"lost game on capture failure");
        }else if(test==1){
            for(int i=0;i<3;i++){
                if(i>0)start();
                sample("钟楼",i).finish("终");log.endRun();
            }
            Set<String> ids=new HashSet<>();
            for(var t:export(3)){
                check(t.meta.getInt("sequence")==1,"sequence did not reset");
                ids.add(t.meta.getString("journey"));
            }
            check(ids.size()==3,"runs merged");
        }else{
            var row=sample("钟楼",1);log.endRun();
            check(!log.canExport(),"partial export");
            try{log.export(TurnLog.ARCHIVE,new ByteArrayOutputStream());throw new AssertionError("partial export allowed");}
            catch(IOException expected){}
            row.finish("完结");
            check(!log.canExport(),"export before disk flush");
            check(only().files.size()==4,"missing nested file");
        }
    }
    private void cold(int test)throws Exception{
        start();var r=sample("古桥",1);
        r.finish("正常");log.endRun();flush();
        if(test==0)log.save(log.freeze(r.id,"slow"));
        restart(test!=1);
        if(test==0){
            check(log.known(r.id)&&log.preview(r.id,true)!=null,"lost pin");
            check(log.preview(r.id,false)!=null,"lost recent");
        }else if(test==1){
            log.beginRun();
            check(!state().getBoolean("recording")&&state().getJSONArray("recent").isEmpty(),"disabled after restart");
        }else{
            start();sample("浮岛",2).finish("正常");
            check(export(2).stream().allMatch(t->t.meta.getInt("sequence")==1),"old run resumed");
            return;
        }
        check(only().id().equals(r.id),"archive lost on restart");
    }
    private void cancel(int test)throws Exception{
        start();var r=sample("渡口",1);
        if(test>0)offer(r);
        if(test==2){confirm(r,false,false,true);r.mark("已起声");}
        r.cut();r.interrupted("又一次中断");r.playback(5);
        var meta=only().meta;
        check(meta.getString("stage").equals(List.of("主动取消","起声前取消","播放已打断").get(test)),"wrong interrupt reason");
        check(meta.getBoolean("remembered")== (test==2),"cancelled answer misremembered");
    }
    private void mute(int test)throws Exception{
        start();var r=sample("旧车站",test+1);
        offer(r);
        if(test==1){log.endRun();flush();check(!log.canExport(),"muted before confirmation");}
        confirm(r,true,false,test!=2);
        var m=only().meta;
        check(m.getBoolean("muted")&&m.getInt("audio")==-1&&m.getInt("shown")>=0,"muted timing");
        check(m.getBoolean("remembered")== (test!=2),"read-only subtitle written to memory");
    }
    private void audioFirst(int test)throws Exception{
        start();var r=sample("旧车站",test+1);offer(r);r.mark("已起声");now+=280;r.playback(test);
        log.endRun();flush();
        check(!log.canExport(),"premature audio archive");
        if(test==2)r.interrupted("未确认");
        else confirm(r,false,true,true);
        var m=only().meta;
        check(m.getInt("gaps")==test&&m.getInt("audio")>=0,"missing playback evidence");
        check(m.getBoolean("byAudio")== (test!=2)&&m.getBoolean("remembered")== (test!=2),"wrong receipt");
        if(test!=2)check(m.getInt("shown")>m.getInt("audio"),"confirmation clock");
    }
    private void speech(int test)throws Exception{
        start();
        int ticket=731589263;
        var mic=log.begin("语音","本机听写",ticket);
        now+=50;
        long ready=now;
        now+=460;mic.partial();now+=70;mic.partial();
        now+=1100;
        mic.recorded(ready,120,900);
        now+=80;mic.finish("已转写");
        flush(); // The rolling row can be released before the editor sends it.
        if(test==2){log.endRun();start();}
        now+=350;
        var ask=log.begin("提问","本机",test==1?ticket+1:ticket);
        now+=120;ask.written();
        now+=700;ask.reply("到了。");ask.mark("待显示");
        now+=20;ask.synthesis();
        now+=80;ask.firstPcm();
        now+=20;ask.firstPcm();
        if(test==1)ask.cut();
        else{
            now+=40;ask.playhead();now+=12;ask.mark("已起声");
            confirm(ask,false,false,false);ask.playback(0);
        }
        now+=1000;ask.playhead();mic.partial();
        var records=export(2);
        var from=records.stream().filter(t->"语音".equals(t.meta.getString("kind"))).findFirst().orElseThrow();
        var to=records.stream().filter(t->"提问".equals(t.meta.getString("kind"))).findFirst().orElseThrow();
        var a=from.meta.getJSONObject("speech");
        var b=to.meta.getJSONObject("speech");
        check(from.files.size()==1&&!from.meta.toString().contains(""+ticket)&&!to.meta.toString().contains(""+ticket),
              "stored microphone input or ticket");
        check(a.getInt("micReady")==50&&a.getInt("firstSound")==170&&a.getInt("partial")==510
              &&a.getInt("lastVoice")==950&&a.getInt("endpoint")==1680,"wrong recording clock");
        check(b.getInt("synthesis")==840&&b.getInt("firstPcm")==920,"wrong synthesis clock");
        check(b.optInt("playhead",-1)==(test==1?-1:980),"late playback callback");
        if(test==0)check(b.getInt("micSequence")==1&&b.getInt("micToAsk")==2110&&b.getInt("firstUpload")==120,
              "lost microphone association");
        else check(!b.has("micSequence")&&!b.has("micToAsk"),"crossed ticket or recording");
    }
    private void videoNotes(int test)throws Exception{
        start();
        var row=log.begin("提问","视频");
        row.attachVideo(new ReplyTransport(false,false));
        row.question("一起追番","台阶旁边呢？");
        String prior="\n01:15 "+JSONObject.quote("短记专用标记，纸船写着「东」");
        String text="早先画面"+prior+"\n观众弹幕=\"我投绿队\"\n朋友说台阶旁边呢？";
        var parts=new org.json.JSONArray().put(new JSONObject().put("type","text").put("text",text));
        var msg=new JSONObject().put("role","user").put("content",test==0?text:parts);
        var body=new JSONObject().put("messages",new org.json.JSONArray().put(msg));
        row.prepared(body.toString().getBytes(UTF_8),test==0?0:1,"synthetic",test==2?"位置改变":prior);
        if(test!=2){
            String card=log.preview(row.id,false).getString("context");
            check(card.contains("我投绿队")&&!card.contains("短记专用")&&!card.contains("台阶旁边"),"mixed watch context");
        }
        var turn=new JSONObject().put("mood","安静").put("line","").put("seen","模型观察专用标记")
                .put("extra","未识别字段专用标记");
        row.answered(new JSONObject().put("choices",new org.json.JSONArray().put(new JSONObject()
            .put("message",new JSONObject().put("content",turn.toString())))).toString());
        row.finish("结束");
        Turn t=only();
        check(t.meta.getBoolean("redactedNotes"),"note omission must survive simultaneous frame omission");
        for(byte[] file:t.files.values())check(!new String(file,UTF_8).contains("专用标记"),"kept transient note");
        if(test==2)check(!t.files.containsKey("request.json"),"mismatched note leaked");
        else check(t.json("request").toString().contains("台阶旁边呢")&&t.json("answer").toString().contains("安静"),
                "lost the question or the spoken mood");
        watchScene(test);
        if(test==0){watchScene(3);watchScene(4);}
    }
    private void watchScene(int test)throws Exception{
        var row=log.begin("提问","视频");
        row.attachVideo(new ReplyTransport(false,false));
        row.question("一起追番","谁在桥边？");
        String prefix="[2026-12-29 22:26] [Notice from 掌机上屏, not a message from the owner.]\n";
        String scene=new JSONObject().put("笔记","私密笔记").put("一起看",new JSONObject()
                .put("此刻弹幕","桥边那只猫").put("之前的画面","私密画面")
                .put("评论",new JSONObject().put("私密","内嵌资料"))).toString();
        String web="\n上一问查到的网页摘录\n观众弹幕=\"私密网页\"";
        String marker="\n[Context]\n- system:airi-runtime-prompt: ";
        Object content=test==0?prefix+"【上屏及记忆，仅作资料】\n"+scene+web+"\n【当前观察】\n新的上屏观察":
            new JSONArray().put(new JSONObject().put("type","text").put("text",prefix+"观众弹幕=\"私密问题\""))
                .put(new JSONObject().put("type","text").put("text",marker+(test==1?scene:"{")))
                .put(new JSONObject().put("type","text").put("text",web));
        if(test>=3)content=marker+scene+"\n\n"+prefix+"私密问题"
                +(test==4?marker+scene.replace("桥边那只猫","私密伪造"):"");
        var messages=new JSONArray().put(new JSONObject().put("role","user").put("content","观众弹幕=\"私密历史\""))
                .put(new JSONObject().put("role","user").put("content",content));
        row.prepared(new JSONObject().put("messages",messages).toString().getBytes(UTF_8),1,"synthetic");
        row.finish("结束");flush();
        String preview=log.preview(row.id,false).optString("context");
        check(!preview.contains("私密")&&preview.contains("桥边那只猫")==(test!=2&&test!=4),"watch scene parsing or privacy");
    }
    private void video(int test)throws Exception{
        start();
        var r=log.begin("提问","对话");
        var transport=new ReplyTransport(false,false);
        r.attachVideo(transport);
        r.question("一起看视频","这是什么？");
        r.selection(43000,"COMPARE","voice",2,false,42100,"桥上有人",-1,"",-1,"",
            "[[40210,\"岸上还有一把伞\"]]",false,TurnLog.FrameChoice.MIC,715,TurnLog.WatchChange.TIMEOUT,TurnLog.WatchChange.LINKED);
        var parts=new org.json.JSONArray();
        for(int i=0;i<=test;i++)parts.put(new JSONObject().put("type","image_url")
            .put("image_url",new JSONObject().put("url","data:image/jpeg;base64,DO_NOT_RETAIN")));
        parts.put(new JSONObject().put("type","text").put("text","看左边"));
        var packet=new JSONObject().put("messages",new org.json.JSONArray().put(new JSONObject()
            .put("role","user").put("content",parts))).toString().getBytes(UTF_8);
        r.prepared(test==2?"DO_NOT_RETAIN".getBytes(UTF_8):packet,test+1,"synthetic");
        r.finish("结束");
        Turn t=only();
        check(t.meta.getString("omitted").equals("video_frames"),"missing redaction mark");
        var watch=t.json("turn").getJSONObject("watch");
        check(watch.getJSONArray("changes").getString(0).equals("TIMEOUT")
            &&watch.getJSONArray("changes").getString(1).equals("LINKED"),"lost playback changes");
        check(!watch.getBoolean("playing")&&watch.getString("frameChoice").equals("MIC")
            &&watch.getLong("frameAgeMs")==715,"missing paused mic frame provenance");
        check(watch.getLong("positionMs")==43000&&watch.getJSONArray("neighbors").getJSONArray(0)
            .getLong(0)==40210&&watch.getString("trigger").equals("voice"),"lost candidate time or source");
        check(!log.preview(r.id,false).toString().contains("岸上还有一把伞"),"unsent candidate visible as model evidence");
        for(byte[] file:t.files.values())check(!new String(file,UTF_8).contains("DO_NOT_RETAIN"),"saved video pixels");
        if(test==2)check(!t.files.containsKey("request.json"),"kept malformed packet");
        else check(t.json("request").toString().contains("看左边")&&new String(packet,UTF_8).contains("DO_NOT_RETAIN"),
            "lost question or edited live packet");
    }
    private void privacy(int test)throws Exception{
        start();var r=sample("花园",1);flush();
        r.answered("{\"usage\":{\"prompt_tokens\":2123},\"choices\":[{\"message\":{\"content\":\"测试\"}}]}");
        String marker="Bearer synthetic_fixture";
        if(test==0)r.question("花园",marker);
        else if(test==1)r.prepared(marker.getBytes(UTF_8),0,"synthetic");
        else r.reply(marker);
        r.finish("已过滤");var t=only();
        check(t.files.size()==1&&t.meta.getString("omitted").equals("sensitive"),"kept sensitive text");
        check(!t.meta.toString().contains("synthetic_fixture"),"marker in metadata");
        check(!t.meta.has("usage"),"filtered turn retained provider counters");
        check(log.preview(r.id,false)==null,"rolling copy visible");
        restart(true);check(log.freeze(r.id,"")==null,"rolling copy on disk");
    }
    private void clear(int test)throws Exception{
        start();var row=sample("灯塔",1);row.finish("终");log.save(log.freeze(row.id,"wrong"));
        if(test==0){
            log.endRun();flush();log.clearRuns();restart(true);
            check(!log.canExport()&&log.known(row.id)&&log.preview(row.id,false)!=null,"clearing archive erased other data");
        }else if(test==1){
            log.stop();restart(false);
            check(log.known(row.id)&&only().id().equals(row.id),"pause erased saved copies");
        }else{
            flush();log.clearRuns();log.delete(row.id);
            check(!log.known(row.id)&&only().id().equals(row.id),"pin deletion or active clear lost journey");
        }
    }
    private void run(String group,int n)throws Exception{
        switch(group){
            case "marathon" -> marathon(n);
            case "rolling" -> rolling(n);
            case "recovery" -> recovery(n);
            case "usage" -> usage(n);
            case "snapshot" -> snapshot(n);
            case "archive" -> archive(n);
            case "cold" -> cold(n);
            case "cancel" -> cancel(n);
            case "mute" -> mute(n);
            case "audioFirst" -> audioFirst(n);
            case "speech" -> speech(n);
            case "video" -> video(n);
            case "notes" -> videoNotes(n);
            case "privacy" -> privacy(n);
            case "clear" -> clear(n);
            default -> throw new IllegalArgumentException(group);
        }
    }
    public static void main(String[] args)throws Exception{
        Path out=Path.of(args[0]);
        int failed=0;
        for(String group:"marathon rolling usage snapshot archive cold cancel mute audioFirst speech privacy video notes clear recovery".split(" ")){
            for(int n=0;n<3;n++){
                String id=group+"-"+(n+1);
                try{
                    new JournalCheck(Files.createDirectory(out.resolve(id))).run(group,n);
                    System.out.println("PASS "+id);
                }catch(Exception|AssertionError error){
                    failed++;System.out.println("FAIL "+id+" "+error);error.printStackTrace();
                }
            }
        }
        if(failed!=0)throw new AssertionError("Journal failures "+failed);
    }
}
