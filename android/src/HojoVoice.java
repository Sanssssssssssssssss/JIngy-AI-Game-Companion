package cn.xiaojing.duo;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Hojo-TTS-Light-40M-V2 presets hojo_zh_f_02 and hojo_zh_f_01.
 * Based on HojoAI/Hojo-TTS-Light, Hojo-TTS-Light-40M/onnx_model.py (Apache-2.0).
 * Java changes: memory-mapped preset, audio-only head, chunked synthesis with overlap.
 * Run constructor, stream and close on one worker. Package assets uncompressed.
 */
public final class HojoVoice implements AutoCloseable {
    public static final int RATE = 24000;
    private static final int H = 512, HOP = 480, MAX = 1024, END = 8000;
    // The Duo needs a full second in reserve while the decoder prepares the next block.
    private static final int FIRST = 58, OVERLAP = 3, AHEAD = 4, HISTORY = 14;
    private static final String DIR = "speech/hojo/";
    private static final String SECOND = "hojo_zh_f_01.bin";
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private OrtSession lm, fine, decoder;
    private final FloatBuffer table;
    private final Source files;
    private FloatBuffer alternate, promptTable;
    private final float[] speaker = new float[192];
    private final double[] random = new double[MAX];
    private final Map<Integer,Integer> ids = new HashMap<>();
    private final Map<Integer,Integer> pairs = new HashMap<>();
    private final String[] past = new String[20];
    private final InverseFFT fft = new InverseFFT();
    private final double[] sorted = new double[END+1];
    private final double[] prob = new double[END+1];
    private final ExecutorService renderer=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"hojo-pcm");
        t.setDaemon(true);
        return t;
    });

    public interface Source { ByteBuffer map(String name) throws IOException; }

    public HojoVoice(AssetManager assets, int threads) throws IOException, OrtException {
        this(name -> {
            if (SECOND.equals(name)) {
                byte[] header = new byte[4 * (16 * H + 192)];
                try (DataInputStream in = new DataInputStream(assets.open("speech/suxin/" + name))) {
                    in.readFully(header);
                }
                return ByteBuffer.wrap(header);
            }
            try (AssetFileDescriptor fd = assets.openFd(DIR+name);
                 FileInputStream input = new FileInputStream(fd.getFileDescriptor())) {
                return input.getChannel().map(FileChannel.MapMode.READ_ONLY,
                        fd.getStartOffset(), fd.getLength());
            }
        }, threads);
    }

    public HojoVoice(Source files, int threads) throws IOException, OrtException {
        this.files = files;
        for (int i=0; i<past.length; i++) {
            past[i] = "past_key_values." + (i/2) + ((i%2==0) ? ".key" : ".value");
        }
        ByteBuffer raw = files.map("voice.bin").order(ByteOrder.LITTLE_ENDIAN);
        table = raw.asFloatBuffer();
        promptTable = table;
        table.position(16*H);
        table.get(speaker);
        raw.position(4*(16*H+192+17685*H));
        raw.asDoubleBuffer().get(random);
        String vocab = StandardCharsets.US_ASCII.decode(files.map("vocab.txt")).toString();
        for (String line : vocab.split("\n")) {
            String[] fields = line.split(" ");
            int a = Integer.parseInt(fields[0]), b = Integer.parseInt(fields[1]);
            if (fields.length==2) ids.put(a,b);
            else pairs.put((a<<16)|b, Integer.parseInt(fields[2]));
        }
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(Math.min(4, Math.max(1, threads)));
            options.setInterOpNumThreads(1);
            options.addConfigEntry("session.intra_op.allow_spinning", "0");
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            lm = env.createSession(files.map("lm.onnx"), options);
            fine = env.createSession(files.map("fine.onnx"), options);
            decoder = env.createSession(files.map("decoder.onnx"), options);
        } catch (IOException | OrtException | RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    private int[] prompt(String text) {
        text = text.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Z}]+", " ");
        if (text.isEmpty() || text.length()>100) throw new IllegalArgumentException("Short phrases only");
        int[] out = new int[text.length()+21];
        int n=0;
        out[n++] = 17662;
        for (int i=0; i<text.length();) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            Integer id = ids.get(c);
            out[n++] = id == null ? 0 : id;
        }
        // Exported merge ranks are consecutive output IDs, all Latin letters.
        for (;;) {
            int rank=Integer.MAX_VALUE, pos=-1;
            for (int i=1; i+1<n; i++) {
                Integer value = pairs.get((out[i]<<16)|out[i+1]);
                if (value!=null && value<rank) { rank=value; pos=i; }
            }
            if (pos<0) break;
            out[pos] = rank;
            System.arraycopy(out, pos+2, out, pos+1, n-pos-2);
            n--;
        }
        out[n++] = 17661;
        out[n++] = 17667;
        for (int j=0; j<16; j++) out[n++] = -(j+1);
        out[n++] = 17668;
        out[n++] = 17660;
        return Arrays.copyOf(out,n);
    }

    private void embedding(int id, float[] dst, int offset) {
        FloatBuffer embeddings = id < 0 ? promptTable : table;
        embeddings.position(id<0 ? (-1-id)*H : (16+id)*H+192);
        embeddings.get(dst,offset,H);
    }

    private OnnxTensor floats(float[] data, long... shape) throws OrtException {
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape);
    }

    private static FloatBuffer data(OrtSession.Result r, int index) {
        return ((OnnxTensor)r.get(index)).getFloatBuffer();
    }

    // Same top-p 0.95, temperature 0.8 and repetition penalty as the reference.
    private int sample(FloatBuffer logits, boolean[] seen, double u) {
        double max = -Double.MAX_VALUE;
        for (int j=0; j<prob.length; j++) {
            double v = logits.get(j);
            if (seen[j]) v = v>0 ? v/1.1 : v*1.1;
            prob[j]=v;
            max=Math.max(max,v);
        }
        double sum=0;
        int count=0;
        for (int j=0; j<prob.length; j++) {
            double p = prob[j] < max-24 ? 0 : Math.exp((prob[j]-max)/0.8);
            prob[j] = p;
            sum+=p;
            // The omitted tail weighs at most 4% of the final sum, so it
            // cannot reach the 95% nucleus. Keep the exact cutoff and draw.
            if (p>0 && p>=sum*(.04/prob.length)) sorted[count++]=p;
        }
        if (count==0) throw new IllegalStateException("Empty speech distribution");
        Arrays.sort(sorted,0,count);
        double keep=0;
        int k=count;
        while (k>0 && keep<=sum*0.95) keep+=sorted[--k];
        double pick = u*keep;
        for (int j=0; j<prob.length; j++) {
            if (prob[j]>=sorted[k] && (pick-=prob[j])<0) return j;
        }
        return END;
    }

    private OrtSession.Result predict(float[] embeddings, int position, OnnxTensor empty,
                                      OrtSession.Result previous) throws OrtException {
        long[] positions = new long[embeddings.length/H];
        for (int j=0; j<positions.length; j++) positions[j]=position+j;
        try (OnnxTensor x=floats(embeddings,1,positions.length,H);
             OnnxTensor p=OnnxTensor.createTensor(env,LongBuffer.wrap(positions),new long[]{1,positions.length})) {
            Map<String,OnnxTensor> feed=new HashMap<>(32);
            feed.put("inputs_embeds",x);
            feed.put("position_ids",p);
            for (int j=0; j<past.length; j++) {
                feed.put(past[j],previous==null ? empty : (OnnxTensor)previous.get(2+j));
            }
            return lm.run(feed);
        }
    }

    /**
     * Synchronous 24 kHz mono float PCM. The sink owns each new array and may
     * throw to abort playback. Returning false from active cancels between ONNX
     * calls. Stop any blocks already queued in the audio player separately.
     */
    public void stream(String text, BooleanSupplier active, Consumer<float[]> sink) throws OrtException {
        generate(text,active,sink,true);
    }

    /** Both presets share the language model and the token table. Only the conditioning differs. */
    public void stream(String text, int tone, BooleanSupplier active, Consumer<float[]> sink)
            throws IOException, OrtException {
        stream(text,tone,active,sink,false);
    }

    // Speech's PCM sink can run on the render worker. Blocks are still delivered
    // in order, with no callback outstanding when stream returns or throws.
    void stream(String text,int tone,BooleanSupplier active,Consumer<float[]> sink,boolean pipeline)
            throws IOException, OrtException {
        try {
            if (tone == 105) {
                if (alternate == null) alternate = files.map(SECOND).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                select(alternate);
            }
            for (String part : phrases(text)) {
                if (!active.getAsBoolean()) return;
                generate(part,active,sink,true,FIRST,pipeline);
            }
        } finally {
            if (tone == 105) select(table);
        }
    }

    // Long answers share a player and a PCM clock. Restart only the small
    // language model, with enough room for pauses before its 1024-token cap.
    static List<String> phrases(String text) {
        if (text.length()<=90) return Collections.singletonList(text);
        ArrayList<String> parts=new ArrayList<>();
        BreakIterator breaks=BreakIterator.getLineInstance(Locale.CHINA);
        breaks.setText(text);
        int from=0;
        while (text.length()-from>56) {
            int remaining=text.length()-from;
            int target=from+remaining/((remaining+45)/46);
            int split=breaks.preceding(target+1);
            if (split<=from+12) split=target;
            if (Character.isLowSurrogate(text.charAt(split))) split--;
            int best=0;
            for (int i=breaks.following(target-12);i!=BreakIterator.DONE&&i<=target+10;i=breaks.next()) {
                int j=i;
                while (j>from&&" 」』）】".indexOf(text.charAt(j-1))>=0) j--;
                if (j==from) continue;
                char last=text.charAt(j-1);
                int score=("。！？!?；;".indexOf(last)>=0?24:"，,、：".indexOf(last)>=0?12:0)-Math.abs(i-target);
                if (score>best) {best=score;split=i;}
            }
            String part=text.substring(from,split).trim();
            if (!part.isEmpty()) parts.add(part);
            from=split;
        }
        String tail=text.substring(from).trim();
        if (!tail.isEmpty()) parts.add(tail);
        return parts;
    }

    private void select(FloatBuffer preset) {
        preset.position(16 * H);
        preset.get(speaker);
        promptTable = preset;
    }

    // Only the primary preset was profiled for short, time-sensitive asides.
    void aside(String text,BooleanSupplier active,Consumer<float[]> sink) throws OrtException {
        generate(text,active,sink,true,48,false);
    }

    void generate(String text, BooleanSupplier active, Consumer<float[]> sink, boolean streaming) throws OrtException {
        generate(text,active,sink,streaming,FIRST,false);
    }

    // An interrupted waiter must still drain the only outstanding decoder job
    // before the next sentence can switch speaker or close the native sessions.
    private static float[] drain(Future<float[]> task) throws OrtException {
        boolean interrupted=false;
        try {
            for(;;)try{return task.get();}
            catch(InterruptedException e){interrupted=true;}
        } catch(ExecutionException e){
            Throwable cause=e.getCause();
            if(cause instanceof OrtException)throw (OrtException)cause;
            if(cause instanceof RuntimeException)throw (RuntimeException)cause;
            if(cause instanceof Error)throw (Error)cause;
            throw new IllegalStateException(cause);
        } finally {
            if(interrupted)Thread.currentThread().interrupt();
        }
    }

    private void generate(String text, BooleanSupplier active, Consumer<float[]> sink, boolean streaming,
                          int initial,boolean pipeline) throws OrtException {
        if (!active.getAsBoolean()) return;
        if (lm==null) throw new IllegalStateException("Voice is closed");
        int[] ids=prompt(text);
        float[] prompt=new float[ids.length*H];
        for (int j=0; j<ids.length; j++) embedding(ids[j],prompt,j*H);
        int limit=Math.min(MAX,Math.max(150,40+text.length()*24));
        boolean[] seen=new boolean[END+1];
        float[] embeddings=new float[limit*H], states=new float[limit*H], step=new float[H];
        int sent=0, count=0, target=initial;
        float[] overlap=null;
        Future<float[]> pending=null;
        OrtSession.Result result=null;
        try (OnnxTensor empty=floats(new float[0],1,1,0,128)) {
            for (int i=0; i<limit && active.getAsBoolean(); i++) {
                OrtSession.Result prev=result;
                result=predict(i==0 ? prompt : step,i==0 ? 0 : ids.length+i-1,empty,prev);
                if (prev!=null) prev.close();
                if (!active.getAsBoolean()) return;
                int token=sample(data(result,0),seen,random[i]);
                if (token==END) break;
                seen[token]=true;
                embedding(token+4,step,0);
                System.arraycopy(step,0,embeddings,count*H,H);
                FloatBuffer hidden=data(result,1);
                hidden.position(hidden.limit()-H);
                hidden.get(states,count*H,H);
                count++;
                if (streaming && count==target+OVERLAP+AHEAD && active.getAsBoolean()) {
                    if(pending!=null){
                        Future<float[]> job=pending;
                        pending=null;
                        overlap=drain(job);
                        if(!active.getAsBoolean())return;
                    }
                    if(pipeline&&sent!=0){
                        // The decoder reads only the completed prefix. The LM
                        // writes new states after it, using a separate session.
                        int from=sent,to=target,limitFrames=count;
                        float[] carry=overlap;
                        pending=renderer.submit(()->emit(states,embeddings,from,to,limitFrames,carry,active,sink));
                    }else overlap=emit(states,embeddings,sent,target,count,overlap,active,sink);
                    sent=target;
                    target+=36;
                }
            }
        } finally {
            try {if (result!=null) result.close();}
            finally {if(pending!=null)overlap=drain(pending);}
        }
        if (!active.getAsBoolean()) return;
        if (count==0) throw new IllegalStateException("No speech tokens");
        if (sent<count) emit(states,embeddings,sent,count,count,overlap,active,sink);
    }

    private float[] emit(float[] states, float[] coarse, int sent, int until, int count,
                        float[] overlap, BooleanSupplier active, Consumer<float[]> sink) throws OrtException {
        int start=Math.max(0,sent-HISTORY);
        int frames=count-start;
        byte[] valid=new byte[frames];
        Arrays.fill(valid,(byte)1);
        Map<String,OnnxTensor> feed=new HashMap<>();
        float[] bits=new float[frames*128];
        try (OnnxTensor h=floats(Arrays.copyOfRange(states,start*H,count*H),1,frames,H);
             OnnxTensor c=floats(Arrays.copyOfRange(coarse,start*H,count*H),1,frames,H);
             OnnxTensor s=floats(speaker,1,speaker.length);
             OnnxTensor v=OnnxTensor.createTensor(env,ByteBuffer.wrap(valid),new long[]{1,frames},OnnxJavaType.BOOL)) {
            feed.put("hidden_states",h);
            feed.put("coarse_embeddings",c);
            feed.put("speaker_embedding",s);
            feed.put("valid_mask",v);
            try (OrtSession.Result result=fine.run(feed)) {
                data(result,0).get(bits);
            }
        }
        if (!active.getAsBoolean()) return null;
        for (int i=0; i<bits.length; i++) bits[i]=bits[i]>0 ? 1f : -1f;
        float[] audio;
        try (OnnxTensor b=floats(bits,frames,128);
             OrtSession.Result r=decoder.run(Collections.singletonMap("bits",b))) {
            if (!active.getAsBoolean()) return null;
            audio=fft.synth(data(r,0),data(r,1),frames);
        }
        int from=(sent-start)*HOP, end=(until-start)*HOP;
        float[] block=Arrays.copyOfRange(audio,from,end);
        if (overlap!=null) {
            for (int j=0; j<overlap.length && j<block.length; j++) {
                float mix=(j+1f)/overlap.length;
                block[j]=mix*block[j]+(1f-mix)*overlap[j];
            }
        }
        if (!active.getAsBoolean()) return null;
        sink.accept(block);
        return until<count ? Arrays.copyOfRange(audio,end,end+OVERLAP*HOP) : null;
    }

    @Override public void close() {
        renderer.shutdown();
        for (OrtSession s : new OrtSession[]{decoder,fine,lm}) {
            if (s!=null) try { s.close(); } catch (OrtException ignored) {}
        }
        lm=null;
        fine=null;
        decoder=null;
    }

    /** 1920-point mixed radix inverse FFT and normalized periodic Hann overlap/add. */
    private static final class InverseFFT {
        static final int N=HOP*4, PAD=(N-HOP)/2;
        final double[] c=new double[N], s=new double[N], window=new double[N];
        final double[] re=new double[N], im=new double[N], a=new double[N], b=new double[N];
        final double[] tmpR=new double[5], tmpI=new double[5];

        InverseFFT() {
            for (int i=0; i<N; i++) {
                c[i]=Math.cos(2*Math.PI*i/N);
                s[i]=Math.sin(2*Math.PI*i/N);
                window[i]=0.5-0.5*c[i];
            }
        }

        void transform(int src, int dest, int stride, int n) {
            if (n==1) { a[dest]=re[src]; b[dest]=im[src]; return; }
            int radix=(n%2==0 ? 2 : n%3==0 ? 3 : 5);
            int m=n/radix;
            for (int k=0; k<radix; k++) transform(src+stride*k,dest+m*k,stride*radix,m);
            for (int j=0; j<m; j++) {
                int x=dest+j;
                if (radix==2) {
                    int y=x+m, f=j*stride;
                    double u=a[y]*c[f]-b[y]*s[f], v=a[y]*s[f]+b[y]*c[f];
                    a[y]=a[x]-u; b[y]=b[x]-v;
                    a[x]+=u; b[x]+=v;
                    continue;
                }
                for (int k=0; k<radix; k++) {
                    tmpR[k]=a[x+k*m];
                    tmpI[k]=b[x+k*m];
                }
                for (int l=0; l<radix; l++) {
                    double u=tmpR[0], v=tmpI[0];
                    for (int k=1; k<radix; k++) {
                        int f=k*(j+l*m)*stride%N;
                        u+=tmpR[k]*c[f]-tmpI[k]*s[f];
                        v+=tmpR[k]*s[f]+tmpI[k]*c[f];
                    }
                    a[x+l*m]=u; b[x+l*m]=v;
                }
            }
        }

        float[] synth(FloatBuffer magnitude, FloatBuffer phase, int frames) {
            float[] pcm=new float[frames*HOP], weight=new float[pcm.length];
            for (int t=0; t<frames; t++) {
                for (int k=0; k<=N/2; k++) {
                    int p=k*frames+t;
                    double mag=Math.min(100,Math.max(1e-12,magnitude.get(p)));
                    double angle=phase.get(p);
                    re[k]=mag*Math.cos(angle); im[k]=mag*Math.sin(angle);
                    if (k!=0 && k<N/2) { re[N-k]=re[k]; im[N-k]=-im[k]; }
                }
                transform(0,0,1,N);
                int start=t*HOP-PAD;
                for (int k=Math.max(0,-start); k<Math.min(N,pcm.length-start); k++) {
                    pcm[start+k]+=a[k]*window[k]/N;
                    weight[start+k]+=window[k]*window[k];
                }
            }
            for (int j=0; j<pcm.length; j++) pcm[j]/=weight[j];
            return pcm;
        }
    }
}
