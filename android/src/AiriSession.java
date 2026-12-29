package cn.xiaojing.duo;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** AIRI owns the turn. Only its current worker can use the native capabilities. */
final class AiriSession {
    interface Host {
        Object perform(JSONObject step) throws Exception;
    }
    private static final class Step {
        final int seq;
        final String json;
        Step(int seq,String json){this.seq=seq;this.json=json;}
    }
    private static final class Turn {
        final int id;
        final boolean ambient;
        final LinkedBlockingQueue<Step> queue=new LinkedBlockingQueue<>(32);
        int last;
        Turn(int id,boolean ambient){this.id=id;this.ambient=ambient;}
    }
    private final BiConsumer<String,JSONArray> post;
    private int generation;
    private volatile Turn pending;
    volatile boolean loaded;
    AiriSession(BiConsumer<String,JSONArray> post){this.post=post;}
    AiriSession(Consumer<String> script){
        this((method,args)->{
            String json=args.toString();
            script.accept("window.JIngySession?."+method+"("+json.substring(1,json.length()-1)+")");
        });
    }
    private void send(String method,JSONArray args){post.accept(method,args);}
    // No model/network work on either WebView thread.
    synchronized void accept(int id,int seq,String json){
        Turn turn=pending;
        if(turn==null||turn.id!=id||seq<=turn.last||json==null)return;
        turn.last=seq;
        if(json.length()>1_200_000||!turn.queue.offer(new Step(seq,json)))finish(null);
    }
    synchronized void finish(String line){
        Turn old=pending;
        if(old==null)return;
        pending=null;
        old.queue.offer(new Step(0,null));
        send("finish",new JSONArray().put(old.id).put(line==null?JSONObject.NULL:line));
    }
    synchronized void clear(){finish(null);send("clear",new JSONArray());}
    JSONObject run(String scope,JSONArray history,String input,boolean ambient,JSONObject context,
                   BooleanSupplier valid,Host host)throws Exception{
        Turn turn;
        synchronized(this){
            if(!valid.getAsBoolean()||pending!=null&&ambient&&!pending.ambient)throw new InterruptedIOException();
            finish(null);
            int through=generation;
            pending=turn=new Turn(++generation,ambient);
            // AIRI counts the incoming turn and trims older complete pairs.
            send("begin",new JSONArray().put(turn.id).put(history).put(input).put(ambient)
                .put(51).put(scope).put(through).put(System.currentTimeMillis()).put(context));
        }
        boolean delivered=false;
        try{
            // Detect a detached renderer. Time in a model or a tool belongs to its own transport.
            final long bridgeWait=TimeUnit.SECONDS.toNanos(8);
            long deadline=System.nanoTime()+bridgeWait;
            while(pending==turn&&valid.getAsBoolean()){
                Step request=turn.queue.poll(250,TimeUnit.MILLISECONDS);
                if(request==null){
                    if(System.nanoTime()-deadline>=0)throw new IOException("AIRI bridge timed out");
                    continue;
                }
                if(request.json==null||pending!=turn||!valid.getAsBoolean())break;
                JSONObject step=new JSONObject(request.json);
                String op=step.getString("op");
                if("error".equals(op))throw new IOException("AIRI");
                if("final".equals(op)){
                    delivered=true; // receipt still waits for the stage
                    return step;
                }
                Object result=host.perform(step);
                synchronized(this){
                    if(pending!=turn||!valid.getAsBoolean())break;
                    send("resume",new JSONArray().put(turn.id).put(request.seq).put(result));
                    deadline=System.nanoTime()+bridgeWait;
                }
            }
            throw new InterruptedIOException();
        }finally{
            if(!delivered)synchronized(this){if(pending==turn)finish(null);}
        }
    }
}
