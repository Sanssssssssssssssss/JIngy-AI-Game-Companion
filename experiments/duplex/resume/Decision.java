package cn.xiaojing.duo;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Replay the observed span and decoder verdict through the unchanged lab policy.
 * Timing, revised endpoints and expiry are simulated in the Python driver. */
public final class Decision {
    private static boolean cuts(int windows,String words){
        if(windows<1||windows>100)throw new IllegalArgumentException();
        int[] count={0};
        PcmBridge.Player track=new PcmBridge.Player(){
            public void pause(){}
            public void resume(){}
            public void flush(){}
        };
        short[] frame=new short[320];
        try(PcmBridge bridge=new PcmBridge(true,true,true,x->++count[0]<=windows,
                (pcm,callback)->{callback.accept(words);return true;},()->0L,track,PcmBridge.Policy.CONFIRM)){
            for(int i=0;i<240;i++){
                bridge.samples(frame,320);
                PcmBridge.Action action=bridge.poll();
                if(action==PcmBridge.Action.CUT)return true;
                if(action==PcmBridge.Action.PLAY&&count[0]>windows)return false;
            }
            throw new AssertionError("unfinished endpoint");
        }
    }
    public static void main(String[] args)throws Exception{
        DataInputStream in=new DataInputStream(System.in);
        int n;
        while((n=in.readInt())!=0){
            byte[] bytes=new byte[in.readUnsignedShort()];
            in.readFully(bytes);
            System.out.write(cuts(n,new String(bytes,StandardCharsets.UTF_8))?1:0);
            System.out.flush();
        }
    }
}
