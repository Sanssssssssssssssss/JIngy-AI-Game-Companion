package cn.xiaojing.duo;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

/** Desktop benchmark. Both voices receive the exact same production decoder blocks. */
public final class VoicePairs {
    private static void save(Path file,float[] pcm,int n,int rate)throws IOException{
        int first=VoiceCurve.start(pcm,n,rate),end=VoiceCurve.end(pcm,n,rate);
        int bytes=(end-first)*2;
        ByteBuffer out=ByteBuffer.allocate(44+bytes).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0x46464952).putInt(36+bytes).putInt(0x45564157); // RIFF, WAVE
        out.putInt(0x20746d66).putInt(16).putShort((short)1).putShort((short)1);
        out.putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16);
        out.putInt(0x61746164).putInt(bytes); // data
        for(int i=first;i<end;i++){
            float f=pcm[i];
            if(!Float.isFinite(f)||Math.abs(f)>=.98f)throw new IOException("Invalid or limited PCM in "+file);
            out.putShort((short)(f*32767));
        }
        Files.write(file,out.array());
    }

    public static void main(String[] args)throws Exception{
        Path model=Path.of(args[0]), fixtures=Path.of(args[1]), dir=Path.of(args[2]);
        Files.createDirectories(dir.resolve("audio"));
        try(HojoVoice voice=new HojoVoice(name->{
            try(FileChannel channel=FileChannel.open(model.resolve(name))){
                return channel.map(FileChannel.MapMode.READ_ONLY,0,channel.size());
            }
        },3); PrintWriter log=new PrintWriter(Files.newBufferedWriter(dir.resolve("bench.tsv")))){
            Set<String> keys=new HashSet<>();
            for(String row:Files.readAllLines(fixtures)){
                String[] fields=row.split("\t");
                String key=fields[0], mood=fields[1], line=fields[2];
                if(!key.matches("[a-z]+[0-9]+")||!keys.add(key)||line.length()>52)throw new IOException(key);
                int rate=VoiceCurve.playbackRate(HojoVoice.RATE,true,mood);
                int[] count=new int[2];
                float[][] pcm=new float[2][24000*22];
                VoiceCurve[] curves={new VoiceCurve(rate,.78f,mood,line),new VoiceCurve(rate,.78f,mood,line,true)};
                long[] first={0},cost={0,0};
                long start=System.nanoTime();
                voice.stream(VoiceCurve.prompt(line),104,()->true,block->{
                    if(first[0]==0)first[0]=System.nanoTime()-start;
                    for(int i=0;i<2;i++){
                        long before=System.nanoTime();
                        count[i]=curves[i].append(block,pcm[i],count[i]);
                        cost[i]+=System.nanoTime()-before;
                    }
                });
                save(dir.resolve("audio/"+key+"-104.wav"),pcm[0],count[0],rate);
                save(dir.resolve("audio/"+key+"-109.wav"),pcm[1],count[1],rate);
                log.println(row+"\t"+first[0]/1000000+"\t"+cost[0]/1000+"\t"+cost[1]/1000);
                log.flush();
            }
        }
    }
}
