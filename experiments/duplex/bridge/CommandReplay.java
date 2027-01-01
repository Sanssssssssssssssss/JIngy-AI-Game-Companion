package cn.xiaojing.duo;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;

/** Desktop probe. Only the bridge's actual endpoint clips go to the local ASR process. */
public final class CommandReplay implements PcmBridge.Decoder {
    private static final DataInputStream IN=new DataInputStream(new BufferedInputStream(System.in));
    private static final DataOutputStream OUT=new DataOutputStream(new BufferedOutputStream(System.out));
    private int now,due;
    private float[] clip;
    private Consumer<String> pending;
    private String words;

    public boolean submit(float[] pcm,Consumer<String> callback){
        if(pending!=null)return false;
        clip=pcm;pending=callback;return true;
    }
    private void tick()throws IOException{
        if(clip!=null){
            ByteBuffer b=ByteBuffer.allocate(clip.length*4).order(ByteOrder.LITTLE_ENDIAN);
            b.asFloatBuffer().put(clip);
            OUT.writeInt(clip.length);OUT.write(b.array());OUT.flush();
            Arrays.fill(clip,0f);clip=null;
            // Run the measured decode time on the virtual clock, including the
            // bridge timeout. Pipe latency and TTS generation are outside the trial.
            int delay=IN.readInt(),len=IN.readInt();
            if(delay<0||len<0||len>4096)throw new IOException("bad verdict");
            byte[] text=new byte[len];IN.readFully(text);
            words=new String(text,StandardCharsets.UTF_8);due=now+delay;
        }
        if(pending!=null&&due<=now){
            pending.accept(words);pending=null;words=null;
        }
    }
    private void play(short[] pcm,OrtEnvironment env,OrtSession model,String mode)throws IOException{
        BridgeCheck.Track player=new BridgeCheck.Track();
        player.overlap="LIVE".equals(mode);
        PcmBridge.Policy policy=player.overlap?PcmBridge.Policy.EARLY_ACK:PcmBridge.Policy.valueOf(mode);
        int duck=-1,ack=-1,restored=-1;
        int hold=-1,cut=-1,resume=-1;
        boolean beforeDecode=false;
        short[] frame=new short[320];
        try(PcmBridge bridge=new PcmBridge(true,true,true,new SileroReplay(env,model),this,()->now,player,policy)){
            for(int i=-16000;i<pcm.length+32000;i+=320){
                // Deliver a non-integral decoder latency before the next 20 ms poll.
                int end=now+20;
                if(pending!=null&&due<=end){now=due;tick();}
                now=end;
                if(bridge.accepting()){
                    if(i>=0&&i<pcm.length)System.arraycopy(pcm,i,frame,0,320);
                    else Arrays.fill(frame,(short)0);
                    bridge.samples(frame,frame.length);
                    tick();
                }
                bridge.poll();
                if(duck<0&&player.divisor==64)duck=now;
                if(ack<0&&player.divisor==8)ack=now;
                if(duck>=0&&restored<0&&player.divisor==1&&!player.paused)restored=now;
                if(hold<0&&player.holds>0)hold=now;
                if(resume<0&&player.resumes>0)resume=now;
                if(cut<0&&player.flushes>0){
                    cut=now;
                    // A sustained utterance cuts first, then submits a draft after silence.
                    beforeDecode=bridge.accepting();
                }
            }
        }
        // A tardy answer must be safe even if the playback trial has ended.
        if(pending!=null){now=due;tick();}
        OUT.writeInt(0);OUT.writeInt(hold);OUT.writeInt(cut);OUT.writeInt(player.resumes);
        OUT.writeInt(resume);OUT.writeBoolean(beforeDecode);
        if(player.overlap){OUT.writeInt(duck);OUT.writeInt(ack);OUT.writeInt(restored);}
        OUT.flush();
    }
    public static void main(String[] args)throws Exception{
        try(OrtEnvironment env=OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions options=new OrtSession.SessionOptions()){
            options.setIntraOpNumThreads(1);options.setInterOpNumThreads(1);
            try(OrtSession model=env.createSession(args[0],options)){
                int n;
                while((n=IN.readInt())!=0){
                    if(n<0||n>16000*8||n%320!=0)throw new IOException("bad fixture");
                    String policy=IN.readUTF();
                    byte[] bytes=new byte[n*2];IN.readFully(bytes);
                    short[] pcm=new short[n];
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
                    new CommandReplay().play(pcm,env,model,policy);
                }
            }
        }
    }
}
