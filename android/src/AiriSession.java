package cn.xiaojing.duo;

import java.io.InterruptedIOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One native request owns one AIRI round. Never wait on the UI or bridge threads. */
final class AiriSession implements PocketAgent.Projection {
    private static final String NOTICE="[Notice from 掌机上屏, not a message from the owner.]\n";
    // AIRI appends this instruction to the current notice only, never to history.
    private static final String QUIET="\n[Speak about this notice only if it fits now, or stay quiet.]";
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("'['yyyy-MM-dd HH:mm'] '",java.util.Locale.ROOT);

    // One envelope for both the AIRI verifier and the offline path. The clock
    // belongs to the captured request, even if the WebView replies a minute later.
    static String user(long time,String text,boolean notice,boolean current){
        String prefix=CLOCK.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
        return prefix+(notice?NOTICE+text+(current?QUIET:""):text);
    }
    private static final class Pending {
        final int id;
        final boolean ambient;
        final CountDownLatch ready=new CountDownLatch(1);
        String result;
        Pending(int id,boolean ambient){this.id=id;this.ambient=ambient;}
    }
    private final BiConsumer<String,JSONArray> dispatch;
    private int generation;
    private Pending pending;
    // A newer turn may have started on another worker when the caller logs this one.
    private final ThreadLocal<String> fallback=new ThreadLocal<>();
    @Override public String fallbackReason(){
        String reason=fallback.get();
        fallback.remove();
        return reason==null?"本机":reason;
    }
    volatile boolean loaded;

    AiriSession(Consumer<String> post){
        this((method,args)->{
            String json=args.toString();
            post.accept("window.JIngySession?."+method+"("+json.substring(1,json.length()-1)+")");
        });
    }
    AiriSession(BiConsumer<String,JSONArray> dispatch){this.dispatch=dispatch;}

    synchronized void projected(int id,String data){
        if(pending==null||id!=pending.id||pending.ready.getCount()==0)return;
        if(data!=null&&data.length()<=16384)pending.result=data;
        pending.ready.countDown();
    }

    private void close(Pending turn,String line){
        if(turn==null||pending!=turn)return;
        pending=null;
        turn.ready.countDown();
        dispatch.accept("finish",new JSONArray().put(turn.id).put(line==null?JSONObject.NULL:line));
    }
    @Override public synchronized void finish(String line){close(pending,line);}

    @Override public JSONArray compose(List<DialogueContext.Round> rounds,String input,boolean ambient,
                                       int limit,BooleanSupplier stopped)throws InterruptedIOException{
        return compose("local",rounds,input,ambient,limit,System.currentTimeMillis(),stopped);
    }
    @Override public JSONArray compose(String scope,List<DialogueContext.Round> rounds,String input,boolean ambient,
                             int limit,long now,BooleanSupplier stopped)throws InterruptedIOException{
        fallback.remove();
        if(!loaded||input.isEmpty()){fallback.set("未就绪");return null;}
        JSONArray pairs=new JSONArray();
        for(DialogueContext.Round r:rounds){
            if(ambient&&!r.player.isEmpty())throw new InterruptedIOException();
            pairs.put(new JSONArray().put(r.time).put(r.player).put(r.answer).put(r.observation));
        }
        Pending turn;
        synchronized(this){
            if(stopped.getAsBoolean())throw new InterruptedIOException();
            if(ambient&&pending!=null&&!pending.ambient)throw new InterruptedIOException();
            close(pending,null);
            turn=pending=new Pending(++generation,ambient);
            // The previous generation is closed here, even if pause dropped its JS receipt.
            dispatch.accept("begin",new JSONArray().put(turn.id).put(pairs).put(input).put(ambient)
                .put(limit).put(scope).put(turn.id-1).put(now));
        }
        boolean accepted=false;
        try{
            // Under load the same scoped transcript is usable natively. Never
            // wait for a resumed WebView, or make a second provider request.
            boolean arrived=turn.ready.await(180,TimeUnit.MILLISECONDS);
            synchronized(this){
                if(pending!=turn||stopped.getAsBoolean())throw new InterruptedIOException();
            }
            if(!arrived){fallback.set("超时");return null;}
            if(turn.result!=null&&turn.result.isEmpty()){fallback.set("空返回");return null;}
            fallback.set("格式拒收");
            if(turn.result==null)return null;
            JSONArray messages=new JSONArray(turn.result);
            if(rounds.size()>=limit||messages.length()!=2*rounds.size()+1)return null;
            for(int i=0;i<messages.length();i++){
                JSONObject m=messages.getJSONObject(i);
                boolean user=(i&1)==0;
                if(!(user?"user":"assistant").equals(m.getString("role")))return null;
                DialogueContext.Round r=i/2<rounds.size()?rounds.get(i/2):null;
                String value=m.getString("content");
                if(!user){
                    if(!r.answer.equals(value))return null;
                    continue;
                }
                boolean notice=r==null?ambient:r.player.isEmpty();
                String original=r==null?input:notice?r.observation:r.player;
                // Only the AIRI envelope may surround a scoped user turn.
                // A matching substring could hide a stale game or another player's text.
                if(!value.equals(user(r==null?now:r.time,original,notice,r==null)))return null;
            }
            accepted=true;
            fallback.remove();
            return messages;
        }catch(JSONException malformed){
            return null;
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }finally{
            if(!accepted)synchronized(this){close(turn,null);}
        }
    }
}
