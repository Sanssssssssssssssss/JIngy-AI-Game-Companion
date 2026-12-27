package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import javax.net.ssl.SSLException;
import java.util.function.BooleanSupplier;

/** Reconnect before upload only. The caller may explicitly retry a confirmed empty completion. */
final class ReplyTransport {
    interface Route { HttpURLConnection open() throws IOException; }
    interface Claim { void beforeWrite() throws IOException; }
    interface Probe {
        default void prepared(byte[] request,int frames,String model){
            prepared(request,frames,model,"");
        }
        void prepared(byte[] request,int frames,String model,String transientNotes);
        void answered(String response);
        void memory(int count,int pairs,String context);
        void written();
    }
    Probe probe;
    Runnable afterUpload;
    String pendingName="";
    volatile String projection="";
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
    // A fresh request scope keeps memory in the local, game-specific projection.
    private final String requestId=java.util.UUID.randomUUID().toString();
    volatile boolean retriedEmpty;
    private final boolean resubmitted;
    boolean retryEmpty(){
        if(aside||recap||resubmitted||retriedEmpty||cancelled||status!=200||received<0||elapsed()>4500)return false;
        close();
        retriedEmpty=true;
        connected=sent=headers=received=-1;
        status=0;
        return true;
    }
    // The local cadence never blocks a human. Honour an actual HTTP Retry-After.
    // Two stable scene changes can be close together. Retain the rolling
    // limit for background uploads without spending it on player questions.
    static final long AUTO_GAP=14_000;
    static long waitFor(boolean aside,long now,long last,long previous,long serverUntil){
        long until=serverUntil;
        if(aside){
            if(last>0&&last<=now)until=Math.max(until,last+AUTO_GAP);
            // Don't take a third slot in the rolling minute. Leave room for follow-ups.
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
    final boolean recap;
    ReplyTransport(boolean aside,boolean recap){this(aside,recap,false);}
    ReplyTransport(boolean aside,boolean recap,boolean resubmitted){
        this.resubmitted=resubmitted;
        this.aside=aside;
        this.recap=recap&&!aside;
    }
    int elapsed(){return (int)((System.nanoTime()-start)/1000000L);}
    String timing(){
        StringBuilder s=new StringBuilder("DeepSeek · ").append(phase);
        if(retriedEmpty)s.append(" · 空答重试");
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
    private void check(BooleanSupplier valid)throws InterruptedIOException{
        if(cancelled || !valid.getAsBoolean())throw new InterruptedIOException();
    }
    HttpURLConnection send(Route route, String key, byte[] bytes, BooleanSupplier valid, Claim claim) throws IOException {
        Runnable uploaded=afterUpload;
        afterUpload=null;
        for(int attempt=0;;attempt++){
            check(valid);
            phase="连接";
            HttpURLConnection c=route.open();
            connection=c;
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(attempt==0?3500:2000);
            c.setReadTimeout(frameVersion>=0?Math.max(1,FRAME_LIMIT_MS-elapsed()):
                aside?8800:recap&&bytes.length>=256*1024?32000:14500);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            c.setRequestProperty("Authorization","Bearer "+key);
            c.setRequestProperty("CommandCode-Session-Id",requestId);
            c.setRequestProperty("x-cmd-zdr","1");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(bytes.length);
            OutputStream stream;
            try {
                check(valid);
                stream=c.getOutputStream();
            } catch(IOException ex) {
                if(aside || attempt!=0 || elapsed()>=4500 || ex instanceof SSLException ||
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
            if(probe!=null)probe.written();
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
