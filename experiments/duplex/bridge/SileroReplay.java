package cn.xiaojing.duo;

import ai.onnxruntime.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Desktop-only detector for the JVM bridge. Reuses the packaged 16 kHz Silero model. */
public final class SileroReplay implements PcmBridge.Detector {
    private final OrtSession session;
    private final OrtEnvironment env;
    private final float[][] input=new float[1][576];
    private float[][][] state=new float[2][1][128];
    private int voiced;
    SileroReplay(OrtEnvironment env,OrtSession session){this.env=env;this.session=session;}
    public boolean voice(float[] pcm){
        System.arraycopy(pcm,0,input[0],64,512);
        try(OnnxTensor x=OnnxTensor.createTensor(env,input);
            OnnxTensor h=OnnxTensor.createTensor(env,state);
            OnnxTensor rate=OnnxTensor.createTensor(env,16000L)){
            Map<String,OnnxTensor> args=new HashMap<>();
            args.put("input",x);args.put("state",h);args.put("sr",rate);
            try(OrtSession.Result r=session.run(args)){
                state=(float[][][])r.get(1).getValue();
                voiced=((float[][])r.get(0).getValue())[0][0]>=.56f?voiced+1:0;
                System.arraycopy(pcm,448,input[0],0,64);
                return voiced>=2;
            }
        }catch(OrtException error){throw new AssertionError(error);}
    }
    private static short[] load(Path path)throws Exception{
        // The project's synthetic PCM fixtures use a standard 44-byte WAV header.
        if(Files.size(path)>1440044)throw new IllegalArgumentException("oversize WAV");
        ByteBuffer wav=ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
        int rate=wav.getInt(24);
        if(wav.getInt(0)!=0x46464952||wav.getInt(8)!=0x45564157||wav.getInt(36)!=0x61746164||
                wav.getShort(20)!=1||wav.getShort(22)!=1||wav.getShort(34)!=16||rate<8000||rate>48000||
                wav.getInt(40)!=wav.limit()-44)throw new IllegalArgumentException("expected mono PCM16 fixture");
        wav.position(44);
        ShortBuffer in=wav.asShortBuffer();
        double ratio=rate/16000.;
        short[] out=new short[(int)(in.limit()/ratio)];
        for(int i=0;i<out.length;i++){
            double at=i*ratio;
            int left=(int)at,right=Math.min(in.limit()-1,left+1);
            out[i]=(short)Math.round(in.get(left)+(in.get(right)-in.get(left))*(at-left));
        }
        return out;
    }
    private static int onset(short[] pcm){
        for(int start=0;start+320<=pcm.length;start+=320){
            double sum=0;
            for(int i=start;i<start+320;i++)sum+=pcm[i]*(double)pcm[i];
            if(Math.sqrt(sum/320)>327.68)return start;
        }
        throw new IllegalArgumentException("silent speech fixture");
    }
    private static int percentile(List<Integer> samples,double fraction){
        if(samples.isEmpty())return -1;
        Collections.sort(samples);return samples.get((int)Math.ceil(samples.size()*fraction)-1);
    }
    private static void replay(OrtEnvironment env,OrtSession session,List<short[]> voices,String mode){
        List<Integer> holds=new ArrayList<>(),cuts=new ArrayList<>();
        int resumes=0,packets=0,decodes=0;
        long start=System.nanoTime();
        for(short[] pcm:voices){
            int first=onset(pcm);
            int end="short".equals(mode)?Math.min(first+4480,pcm.length):pcm.length;
            BridgeCheck.Track track=new BridgeCheck.Track();
            int[] time={0},calls={0};
            try(PcmBridge bridge=new PcmBridge(true,true,true,new SileroReplay(env,session),
                (audio,done)->{calls[0]++;done.accept("嗯");return true;},()->time[0],track)){
                short[] frame=new short[320];
                boolean held=false,cut=false;
                for(int offset=-16000;offset<end+16000&&bridge.accepting();offset+=320){
                    Arrays.fill(frame,(short)0);
                    if(offset>=0&&offset<end&&!"silence".equals(mode))
                        System.arraycopy(pcm,offset,frame,0,Math.min(320,end-offset));
                    time[0]+=20;
                    if(!bridge.samples(frame,320))throw new AssertionError("stale input");
                    packets++;
                    bridge.poll();
                    int lag=time[0]-1000-first/16;
                    if(!held&&track.holds!=0){held=true;holds.add(lag);}
                    if(track.flushes==1&&!cut){cuts.add(lag);cut=true;}
                }
                resumes+=track.resumes;decodes+=calls[0];
            }
        }
        double ratio=(System.nanoTime()-start)/(packets*20e6);
        if(mode.equals("silence")&&(!holds.isEmpty()||decodes!=0))throw new AssertionError("silence");
        System.out.printf(Locale.ROOT,"%s n=%d holds=%d hold_p50_ms=%d hold_p95_ms=%d cut=%d cut_p50_ms=%d resume=%d frames=%d local_clips=%d compute_ratio=%.5f%n",
            mode,voices.size(),holds.size(),percentile(holds,.5),percentile(holds,.95),cuts.size(),percentile(cuts,.5),resumes,packets,decodes,ratio);
    }
    public static void main(String[] args)throws Exception{
        List<short[]> voices=new ArrayList<>();
        try(DirectoryStream<Path> files=Files.newDirectoryStream(Paths.get(args[1]),"r*-104.wav")){
            for(Path path:files)if(path.getFileName().toString().matches("r[0-9]+-104[.]wav"))voices.add(load(path));
        }
        if(voices.isEmpty())throw new IllegalArgumentException("no synthesized r*-104.wav");
        try(OrtEnvironment env=OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions options=new OrtSession.SessionOptions()){
            options.setInterOpNumThreads(1);options.setIntraOpNumThreads(1);
            try(OrtSession session=env.createSession(args[0],options)){
                for(String mode:new String[]{"silence","short","speech"})replay(env,session,voices,mode);
            }
        }
    }
}
