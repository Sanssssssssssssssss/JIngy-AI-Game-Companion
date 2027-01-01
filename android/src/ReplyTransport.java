package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import javax.net.ssl.SSLException;
import java.util.function.BooleanSupplier;

/** One foreground repair per turn, shared by connection, gateway and answer failures. */
final class ReplyTransport {
    interface Route { HttpURLConnection open(String requestId) throws IOException; }
    interface Claim { void beforeWrite() throws IOException; }
    interface Probe {
        default void prepared(byte[] request,int frames,String model){
            prepared(request,frames,model,"");
        }
        void prepared(byte[] request,int frames,String model,String transientNotes);
        void answered(String response);
        void memory(int count,int pairs,String context);
        void written();
        // Test-only opt-in. Tool continuations can include private reasoning on the wire.
        default void uploaded(byte[] request) {}
        default void budget(String json,int deadlineMs) {}
        default void webAttempt(String op,String engine,String host,long ms,int count,String status,int http,
                                java.util.Map<String,Integer> stages) {}
        default void webResult(String id,String name,String value) {}
    }
    Probe probe;
    private boolean recorded;
    volatile int modelCalls;
    private final java.util.ArrayList<String> tools=new java.util.ArrayList<>();
    synchronized void tool(String name){
        if(tools.size()<128)tools.add(name);
    }
    synchronized java.util.List<String> tools(){return new java.util.ArrayList<>(tools);}
    void initialPacket(byte[] bytes,int images,String model,String notes){
        if(recorded||probe==null)return;
        recorded=true;
        probe.prepared(bytes,images,model,notes);
    }
    Runnable afterUpload;
    boolean atOpening,prime,routine;
    interface Events { void emit(String type,String text,String mood); }
    Events events;
    String origin="玩家输入";
    // Per request, never recovered from retries or carried into a new scene.
    static final class Mic {
        final int from,request;
        final boolean later;
        final String overlap;
        Mic(int from,int request,boolean later,int offset,int length){
            this.from=from;this.request=request;this.later=later;
            overlap=!later&&offset>=0&&offset<=length&&length>0&&length<=240?
                "朋友插话时小鲸的语音大约播了 "+offset+" / "+length+" 字，字幕可能已显示全文。":null;
        }
    }
    Mic mic;
    long previousPosition=-1,imagePosition=-1;
    enum ReadPage { CURRENT, PREVIOUS }
    ReadPage readPage;
    void event(String type,String text,String mood){
        if(!cancelled&&events!=null)events.emit(type,text,mood);
    }
    static final int TOOL_MS=180_000;
    volatile boolean extended;
    private boolean researching;
    void extend(boolean web){
        if(web&&!researching){
            researching=extended=true;
            event("agentResearch","","");
        }else if(!extended){
            extended=true;
            event("agentThinking","","");
        }
    }
    volatile String projection="";
    volatile String provider="";
    static final int FRAME_LIMIT_MS=24000;
    private volatile long frameVersion=-1;
    void singleFrame(long version){frameVersion=version;}
    static boolean inFrameGrace(long elapsed,long deadline){
        return elapsed>=deadline&&elapsed<=FRAME_LIMIT_MS;
    }
    boolean acceptsFrame(long revision){
        return frameVersion>=0&&revision==frameVersion&&!cancelled&&sent>=0&&(status==0||status==200);
    }
    final long start=System.nanoTime();
    private final boolean aside;
    private volatile HttpURLConnection connection;
    private volatile boolean cancelled;
    volatile String phase="准备";
    volatile boolean reconnected;
    volatile int retrySeconds;
    volatile int connected=-1, sent=-1, headers=-1, received=-1, shown=-1, audio=-1, status;
    static final String MODEL="deepseek/deepseek-v4.1-flash";
    static final String ENDPOINT="https://api.commandcode.ai/provider/v1/chat/completions";
    // PocketAgent supplies an opaque ID for the current conversation.
    String conversationId;
    volatile boolean retriedEmpty;
    volatile int retriedStatus;
    private final boolean resubmitted;
    private boolean scene;
    private int size;
    static final int PLAYER_REPLY_MS=16_000,TEXT_REPLY_MS=100_000;
    private int playerLimit=PLAYER_REPLY_MS;
    // With no live frame the initial decision cannot go stale as the picture moves.
    void textOnly(){playerLimit=TEXT_REPLY_MS;}
    // The player asked about the captured game frame. Keep the upload's
    // remaining lifetime for the answer, including on paired captures.
    void gameFrame(){playerLimit=FRAME_LIMIT_MS;}
    private int answerLimit(){
        if(aside)return 10_500;
        return scene?PLAYER_REPLY_MS:playerLimit;
    }
    int replyDeadline(){return extended?TOOL_MS:answerLimit();}
    void sceneBound(){scene=true;}
    boolean retrying(){return reconnected||retriedEmpty||retriedStatus!=0;}
    boolean canDefer(){return !aside&&!resubmitted&&!retrying();}
    private int cutoff(){return scene||frameVersion>=0?2500:4500;}
    private boolean canRepair(long delay){
        return canDefer()&&!recap&&!cancelled&&!Thread.currentThread().isInterrupted()
            &&elapsed()+delay<cutoff()&&(sent<0||size<=512*1024);
    }
    private void resetAttempt(){
        close();
        connected=sent=headers=received=-1;
        status=0;
    }
    boolean retryEmpty(){
        if(status!=200||received<0||!canRepair(0))return false;
        retriedEmpty=true;
        resetAttempt();
        return true;
    }
    // A timeout or disconnect after writing has an unknown outcome. Only
    // explicit short gateway failures qualify, never an ambiguous 504.
    boolean retryUnavailable(String after,BooleanSupplier valid)throws IOException{
        if(status!=502&&status!=503)return false;
        long delay=retryDelay(after,System.currentTimeMillis());
        if(after!=null&&delay==0&&!"0".equals(after.trim()))return false;
        delay=Math.max(200,delay);
        return delay<=1000&&retryStatus(delay,valid);
    }
    // A video can keep playing while the server is busy. Reuse the same
    // request bytes after an explicit short refusal, or leave the draft.
    boolean retryPinned(long delay,BooleanSupplier valid)throws IOException{
        return status==429&&delay>0&&delay<=2000&&retryStatus(delay+50,valid);
    }
    private boolean retryStatus(long delay,BooleanSupplier valid)throws IOException{
        if(!canRepair(delay))return false;
        retriedStatus=status;
        resetAttempt();
        phase="重连";
        long until=elapsed()+delay;
        while(true){
            check(valid);
            long remaining=until-elapsed();
            if(remaining<=0)break;
            try{Thread.sleep(Math.min(80,remaining));}
            catch(InterruptedException stop){
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        }
        return true;
    }
    // The local cadence never blocks a human. Honour an actual HTTP Retry-After.
    // Two stable scene changes can be close together. Retain the rolling
    // limit for background uploads without spending it on player questions.
    static final long AUTO_GAP=14_000;
    static long waitFor(boolean aside,long now,long last,long previous,long serverUntil){
        return waitFor(aside,false,now,last,previous,serverUntil);
    }
    static long waitFor(boolean aside,boolean peak,long now,long last,long previous,long serverUntil){
        long until=serverUntil;
        if(aside){
            if(last>0&&last<=now)until=Math.max(until,last+(peak?4600:AUTO_GAP));
            // The caller supplies the oldest slot for this activity.
            if(previous>0&&previous<=now)until=Math.max(until,previous+61_000);
        }
        return Math.max(0,until-now);
    }
    static long retryDelay(String value,long now){
        if(value==null)return 0;
        value=value.trim();
        try{
            long ms;
            if(value.matches("[0-9]{1,9}"))ms=Long.parseLong(value)*1000;
            else ms=java.time.ZonedDateTime.parse(value,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli()-now;
            return Math.min(86_400_000L,Math.max(0,ms));
        }catch(java.time.DateTimeException|ArithmeticException invalid){return 0;}
    }
    // Command Code can return a quota window in the error body alone.
    // Only accept its UTC timestamp. No server message reaches the stage.
    static long commandDelay(String error,long now){
        java.util.regex.Matcher reset=java.util.regex.Pattern.compile(
            "\\bresets at (\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(?:\\.\\d{1,9})?Z)\\b").matcher(error);
        if(!reset.find())return 0;
        try{
            long ms=java.time.Instant.parse(reset.group(1)).toEpochMilli()-now;
            return ms>0&&ms<=86_400_000L?ms:0;
        }catch(java.time.DateTimeException invalid){return 0;}
    }
    static String busyMessage(long delay){
        if(delay<=0)return "暂时连不上，你的话还在。";
        if(delay<60000)return "这句先留着，过一会儿再聊。";
        java.time.ZonedDateTime now=java.time.ZonedDateTime.now(),then=now.plusNanos(delay*1_000_000L);
        if(then.getSecond()!=0||then.getNano()!=0)then=then.plusMinutes(1).withSecond(0).withNano(0);
        String day=now.toLocalDate().equals(then.toLocalDate())?"":"明天 ";
        return "这句先留着，预计 "+day+then.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm",java.util.Locale.ROOT))+" 能接着聊。";
    }
    final boolean recap;
    ReplyTransport(boolean aside,boolean recap){this(aside,recap,false);}
    ReplyTransport(boolean aside,boolean recap,boolean resubmitted){
        this.resubmitted=resubmitted;
        this.aside=aside;
        this.recap=recap&&!aside;
    }
    int elapsed(){return (int)((System.nanoTime()-start)/1000000L);}
    String timing(){
        StringBuilder s=new StringBuilder(provider.isEmpty()?"":provider+" · ").append(phase);
        if(retriedEmpty)s.append(" · 回复重试");
        if(retriedStatus!=0)s.append(" · 重试前 HTTP ").append(retriedStatus);
        if(reconnected)s.append(" · 已重连");
        if(status>0)s.append(" · HTTP ").append(status);
        String[] names={"连接","发完","响应","读完","字幕","起声"};
        int[] times={connected,sent,headers,received,shown,audio};
        for(int i=0;i<times.length;i++)if(times[i]>=0)s.append(" · ").append(names[i]).append(' ').append(times[i]).append("ms");
        return s.toString();
    }
    // A stalled request is eligible only while waiting for a response. Never cover
    // a rejected request, a partial upload or an answer that is already parsing.
    boolean awaitingResponse(){
        return !aside && !cancelled && connection!=null && sent>=0 && received<0 && (status==0 || status==200);
    }
    void cancel(){
        cancelled=true;
        HttpURLConnection c=connection;
        if(c!=null)new Thread(c::disconnect,"whale-cancel").start();
    }
    private boolean bounded(){
        return retrying()||!aside&&!recap&&frameVersion<0;
    }
    void check(BooleanSupplier valid)throws InterruptedIOException{
        if(cancelled||Thread.currentThread().isInterrupted()||!valid.getAsBoolean())throw new InterruptedIOException();
        if(extended?elapsed()>=TOOL_MS:retrying()&&sent<0&&elapsed()>=cutoff()||bounded()&&elapsed()>=answerLimit())
            throw new SocketTimeoutException();
    }
    HttpURLConnection send(Route route, byte[] bytes, BooleanSupplier valid, Claim claim) throws IOException {
        size=bytes.length;
        Runnable uploaded=afterUpload;
        afterUpload=null;
        for(;;){
            check(valid);
            phase="连接";
            HttpURLConnection c;
            OutputStream stream;
            try {
                if(conversationId==null)conversationId=java.util.UUID.randomUUID().toString();
                c=route.open(conversationId);
                connection=c;
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                int connect=retrying()?Math.max(1,Math.min(1800,cutoff()-elapsed())):3500;
                c.setConnectTimeout(connect);
                int margin=retrying()?connect:scene?300:800;
                c.setReadTimeout(extended?Math.max(1,TOOL_MS-elapsed()):bounded()?Math.max(1,answerLimit()-elapsed()-margin):
                    frameVersion>=0?Math.max(1,FRAME_LIMIT_MS-elapsed()):
                    aside?8800:recap&&bytes.length>=256*1024?32000:14500);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                check(valid);
                stream=c.getOutputStream();
            } catch(IOException ex) {
                if(!canRepair(0) || ex instanceof SSLException ||
                    !(ex instanceof SocketException || ex instanceof SocketTimeoutException || ex instanceof UnknownHostException))throw ex;
                check(valid);
                close();
                reconnected=true;
                continue;
            }
            connected=elapsed();
            phase="发送";
            try(OutputStream out=stream){
                check(valid);
                claim.beforeWrite();
                check(valid);
                out.write(bytes);
            }
            sent=elapsed();
            check(valid);
            phase="等回复";
            if(uploaded!=null)uploaded.run();
            if(probe!=null){probe.written();probe.uploaded(bytes);}
            status=c.getResponseCode();
            headers=elapsed();
            check(valid);
            phase=status==200?"读回复":"服务返回";
            return c;
        }
    }
    void close(){
        afterUpload=null;
        HttpURLConnection c=connection;
        connection=null;
        if(c!=null)c.disconnect();
    }
}
