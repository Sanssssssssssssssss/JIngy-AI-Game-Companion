package cn.xiaojing.duo;

import android.content.Context;
import android.content.res.AssetManager;

import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** A single 16 kHz utterance. Recording and level processing stay on the worker. */
public final class Listen {
    private static final int RATE = 16000, FRAME = RATE / 50, LIMIT = 30;
    private static final float[] EMPTY = new float[0];
    private final Context app;
    private final AssetManager assets;
    private volatile Capture current;
    private volatile boolean speechDetected;
    private boolean earlyOnly;
    private int firstSoundMs = -1;
    private int lastVoiceMs = -1;
    int firstSoundMs(){ return firstSoundMs; }
    int lastVoiceMs(){ return lastVoiceMs; }
    // A speaker tail may be decoded as the same short word by both recognizers.
    // Keep all PCM and the draft. Only suppress unattended delivery on linked speakers.
    boolean earlyOnly(){ return earlyOnly; }

    public Listen() { app = null; assets = null; }
    public Listen(Context context) { app = context.getApplicationContext(); assets = app.getAssets(); }

    private static final class Capture {
        volatile Recorder mic;
        volatile boolean cancelled, finished;
        void end(boolean discard) {
            if (discard) cancelled = true;
            finished = true;
            Recorder recorder = mic;
            if (recorder != null) recorder.stop();
        }
    }

    public boolean heard() { return speechDetected; }

    private synchronized void markSpeech(Capture c) {
        if (!c.cancelled) speechDetected = true;
    }

    public void stop() {
        Capture c = current;
        if (c != null) c.end(true);
        synchronized (this) {
            if (current == c || current == null) speechDetected = false;
        }
    }
    public void finish() { Capture c = current; if (c != null) c.end(false); }

    public float[] record(BooleanSupplier active) throws Exception {
        return record(active, false, null);
    }

    /** Manual by default. Meter callbacks run on the capture worker, never on the UI thread. */
    public float[] record(BooleanSupplier active, boolean auto, IntConsumer meter) throws Exception {
        return record(active, auto, meter, null);
    }

    /** Untrimmed 16 kHz input for live captions. Queue it off this thread to keep recording. */
    public float[] record(BooleanSupplier active, boolean auto, IntConsumer meter,
                          Consumer<float[]> samples) throws Exception {
        return record(active,auto,meter,samples,()->{},()->false);
    }

    public float[] record(BooleanSupplier active, boolean auto, IntConsumer meter,
                          Consumer<float[]> samples, Runnable ready, BooleanSupplier held) throws Exception {
        return record(active,auto,meter,samples,ready,held,null);
    }

    /** Per recording. Silero can miss a soft two-syllable reply under game noise. */
    static final class SoftReply {
        private static final int MAX = 5 * RATE;
        private static final int SETTLE = 62 * FRAME;
        private volatile String partial = "";
        private String previous = "";
        private int changed, count;
        private float[] data = EMPTY;

        void update(String text) { partial = candidate(text); }

        boolean settled(int count) {
            String text = partial;
            if (!text.equals(previous)) {
                previous = text;
                changed = count;
            }
            return !text.isEmpty() && count - changed >= SETTLE;
        }

        // Reuse the capture buffer until the streaming decoder has flushed. Long
        // silences need no second copy, even if the player holds for 30 seconds.
        void retain(float[] samples, int length) {
            if (length < RATE / 4) return;
            data = samples;
            count = length;
        }

        boolean available() { return count != 0; }

        float[] clip(String words) {
            // A held button can leave more than five seconds of silence after
            // the reply. If only the flush found it, take the latest audio.
            int end = count;
            if (count > MAX && !words.isEmpty() && words.equals(previous))
                end = Math.min(count, changed + SETTLE);
            float[] result = words.isEmpty() ? EMPTY :
                    Arrays.copyOfRange(data, Math.max(0, end - MAX), end);
            data = EMPTY;
            count = 0;
            return result;
        }

        static String candidate(String text) {
            String words = text.replaceAll("[^\\p{L}\\p{N}]", "");
            int n = words.codePointCount(0, words.length());
            return n >= 2 && n <= 16 ? words : "";
        }
    }

    float[] record(BooleanSupplier active, boolean auto, IntConsumer meter,
                   Consumer<float[]> samples, Runnable ready, BooleanSupplier held, SoftReply soft) throws Exception {
        return record(active, auto, meter, samples, ready, held, soft, null);
    }

    float[] record(BooleanSupplier active, boolean auto, IntConsumer meter,
                   Consumer<float[]> samples, Runnable ready, BooleanSupplier held, SoftReply soft,
                   Consumer<float[]> checkPause) throws Exception {
        return record(active,auto,meter,samples,ready,held,soft,checkPause,null);
    }

    float[] record(BooleanSupplier active, boolean auto, IntConsumer meter,
                   Consumer<float[]> samples, Runnable ready, BooleanSupplier held, SoftReply soft,
                   Consumer<float[]> checkPause, Predicate<float[]> agrees) throws Exception {
        return record(active,auto,meter,samples,ready,held,soft,checkPause,agrees,null,false);
    }

    float[] record(BooleanSupplier active, boolean auto, IntConsumer meter,
                   Consumer<float[]> samples, Runnable ready, BooleanSupplier held, SoftReply soft,
                   Consumer<float[]> checkPause, Predicate<float[]> agrees, Supplier<String> preview,
                   boolean call) throws Exception {
        Capture c = new Capture();
        synchronized (this) {
            if (current != null) throw new IllegalStateException("话筒还在使用中。");
            speechDetected = false;
            earlyOnly = false;
            firstSoundMs = -1;
            lastVoiceMs = -1;
            current = c;
        }
        Recorder mic = null;
        Vad vad = null;
        boolean complete = false;
        try {
            if (c.finished || !active.getAsBoolean()) return EMPTY;
            mic = new Recorder(app, RATE);
            if (c.finished || !active.getAsBoolean()) return EMPTY;
            mic.start();
            c.mic = mic;
            if(c.finished || !active.getAsBoolean())return EMPTY;
            ready.run();
            long deadline = System.nanoTime() + LIMIT * 1_000_000_000L;
            vad = detector();
            Gate gate = new Gate(auto, meter, vad,call);
            int sent = 0, idleSamples = 0;
            short[] frame = new short[FRAME];
            while (!c.finished && active.getAsBoolean() && System.nanoTime() < deadline) {
                int n = mic.read(frame);
                if (n == 0 && !c.finished) { Thread.sleep(10); continue; }
                if (n <= 0 || c.cancelled || !active.getAsBoolean()) break;
                boolean done = gate.add(frame, n);
                // OpenSkydive's detector keeps pre-roll until a speech edge.
                // Slide the existing buffer instead of reopening AudioRecord
                // or sending hours of silence to the streaming recognizer.
                if(call && gate.onset < 0){
                    gate.retainLead();
                    if((idleSamples+=n)>=RATE*15){
                        idleSamples=0;
                        deadline=System.nanoTime()+LIMIT*1_000_000_000L;
                        ready.run();
                    }
                    continue;
                }
                if(call && !speechDetected){
                    sent=gate.leadStart();
                    deadline=System.nanoTime()+LIMIT*1_000_000_000L;
                }
                if (firstSoundMs < 0 && gate.firstSound >= 0)
                    firstSoundMs = gate.firstSound * 1000 / RATE;
                if (gate.onset >= 0 && !speechDetected) markSpeech(c);
                // Match the streaming decoder's 40 ms batch so the two queues never stack.
                if (samples != null && gate.count - sent >= 2 * FRAME && !c.cancelled && active.getAsBoolean()) {
                    samples.accept(Arrays.copyOfRange(gate.data, sent, gate.count));
                    sent = gate.count;
                }
                if (gate.onset < 0 && soft != null && soft.settled(gate.count) && auto) done = true;
                if (gate.end(done,held,checkPause,agrees,preview)) break;
            }
            if (c.cancelled || !active.getAsBoolean()) return EMPTY;
            float[] result = gate.samples();
            if (gate.last > 0) lastVoiceMs = gate.last * 1000 / RATE;
            earlyOnly = gate.last > 0 && gate.last <= RATE * 2 / 5;
            if (result.length != 0 && !speechDetected) markSpeech(c);
            if (samples != null && gate.count > sent && !c.cancelled && active.getAsBoolean())
                samples.accept(Arrays.copyOfRange(gate.data, sent, gate.count));
            complete = !c.cancelled && active.getAsBoolean();
            if (complete && result.length == 0 && soft != null) soft.retain(gate.data, gate.count);
            return complete ? result : EMPTY;
        } finally {
            c.mic = null;
            try {
                if (mic != null) mic.close();
            } finally {
                if (!complete || c.cancelled) speechDetected = false;
                current = null;
                if (vad != null) vad.release();
            }
        }
    }

    // Create after starting the recorder so the first syllable is already buffered.
    Vad detector() {
        if (assets == null) return null;
        try {
            SileroVadModelConfig model = new SileroVadModelConfig();
            model.setModel("speech/sense/silero_vad_16k_op15.onnx");
            model.setWindowSize(512);
            model.setThreshold(.56f);
            model.setMinSpeechDuration(.064f);
            model.setMinSilenceDuration(.032f);
            model.setMaxSpeechDuration(LIMIT + 1);
            VadModelConfig config = new VadModelConfig();
            config.setSileroVadModelConfig(model);
            config.setSampleRate(RATE);
            config.setNumThreads(1);
            return new Vad(assets, config);
        } catch (RuntimeException | LinkageError unavailable) {
            return null; // The adaptive level detector still works without a native backend.
        }
    }

    /** 20 ms frames, start/hold hysteresis and a lookback for soft initial consonants. */
    static final class Gate {
        private final float[] data = new float[RATE * LIMIT];
        private final boolean auto;
        private final IntConsumer meter;
        private final Vad vad;
        private final float[] window = new float[512];
        private int processed, firstSound = -1;
        private float envelope;
        private double meterPower, pausePower;
        private final VoicePause pause;
        private int graceUntil;
        private int meterSamples;
        private int count, onset = -1, last, votes;
        private int checkedUntil = -1, checks;
        private float[] checked;
        private float previous, high;
        private double floor;

        Gate(boolean auto, IntConsumer meter) {
            this(auto, meter, null, false);
        }

        Gate(boolean auto, IntConsumer meter, Vad vad, boolean call) {
            this.pause = new VoicePause(call);
            this.vad = vad;
            this.auto = auto;
            this.meter = meter;
        }

        boolean add(short[] input, int n) {
            double power = 0;
            n = Math.min(n, data.length - count);
            if (n == 0) return true;
            for (int i = 0; i < n; i++) {
                float x = input[i] / 32768f;
                // DC blocker with a corner near 70 Hz; no transient on first sample.
                high = count == 0 ? 0 : x - previous + .973f * high;
                previous = x;
                data[count++] = high;
                power += high * high;
            }
            // Silero confirms speech several frames late. Use the earliest
            // audible frame for overlap checks, never for discarding speech.
            if (firstSound < 0 && power > 1e-6 * n) firstSound = count - n;
            if (meter != null) {
                meterPower += power;
                meterSamples += n;
                if (meterSamples >= RATE / 10) {
                    // Show the input before normalization, from -66 to -6 dBFS.
                    double db = 10 * Math.log10(Math.max(1e-9, meterPower / meterSamples));
                    meter.accept((int)Math.round(Math.max(0, Math.min(100, (db + 66) * 100 / 60))));
                    meterSamples = 0;
                    meterPower = 0;
                }
            }
            if (vad != null) detectSpeech(false);
            else detectLevel(Math.sqrt(power / n));
            if (count == data.length) return true;
            if (!auto || onset < 0) return false;
            int gap=count-last;
            if(vad!=null && gap>=FRAME*12 && power/n>Math.max(1e-6,6*pausePower))pause.burst(count);
            int cutoff=(last-onset<RATE?62:58)+(vad==null?6:0);
            if(gap<FRAME*12){pausePower=0;graceUntil=0;}
            else if(gap<FRAME*(cutoff-9))pausePower=.92*pausePower+.08*power/n;
            // A new syllable can arrive before Silero has confirmed its first 32 ms windows.
            // Grant a single short extension per pause. Steady game noise cannot keep it open.
            else if(vad!=null && graceUntil==0 && power/n>Math.max(1e-6,6*pausePower))
                graceUntil=last+FRAME*(cutoff+14);
            return gap>=FRAME*cutoff && count>=graceUntil;
        }

        private void detectSpeech(boolean finish) {
            // A tap to finish can land in the middle of Silero's last 32 ms window.
            int limit = finish ? count + 3 * window.length : count;
            while (processed + window.length <= limit) {
                int n = Math.max(0, Math.min(window.length, count - processed));
                // Give the detector headroom for whispers. The ASR signal stays untouched.
                envelope *= .96f;
                for (int i = 0; i < n; i++)
                    envelope = Math.max(envelope, Math.abs(data[processed + i]));
                float gain = Math.min(5, Math.max(1, .05f / Math.max(.001f, envelope)));
                for (int i = 0; i < n; i++) window[i] = gain * data[processed + i];
                Arrays.fill(window, n, window.length, 0);
                processed += window.length;
                vad.acceptWaveform(window);
                if (vad.isSpeechDetected()) {
                    pause.voice(n);
                    last = Math.min(count, processed);
                    if (onset < 0) onset = last;
                }
                while (!vad.empty()) vad.pop();
            }
        }

        private void detectLevel(double rms) {
            // Several devices report digital zero until the microphone route settles.
            if (floor < .00004) floor = rms;
            boolean voice = rms > Math.max(.0006, floor * (onset < 0 ? 1.85 : 1.4));
            if (!voice) floor += (rms - floor) * (rms < floor ? .18 : .045);
            votes = ((votes << 1) | (voice ? 1 : 0)) & 63;
            if (onset < 0 && Integer.bitCount(votes) >= 4) onset = count;
            if (onset >= 0 && voice) last = count;
        }

        // The decoder uses 400 ms of trailing audio, but we keep listening much longer.
        // Start correction during that gap, at most twice for an utterance with pauses.
        void checkPause(Consumer<float[]> start) {
            if (!auto || onset < 0 || last == checkedUntil || checks >= 2 ||
                    count - last < pause.checkAfter || last - onset > RATE * 12) return;
            checkedUntil = last;
            checks++;
            checked = clip();
            start.accept(checked);
        }

        boolean confirmed(Predicate<float[]> agrees) {
            return auto && vad!=null && checked!=null && last==checkedUntil && graceUntil==0
                    && pause.ready(count,last) && agrees.test(checked);
        }

        boolean end(boolean done, BooleanSupplier held, Consumer<float[]> start,
                    Predicate<float[]> agrees, Supplier<String> preview) {
            if (count == data.length) return true;
            if (held.getAsBoolean()) return false;
            if (!done) {
                if (start == null) return false;
                checkPause(start);
                if (agrees == null || !confirmed(agrees)) return false;
            }
            // A trusted quick-mode preview may delay an otherwise valid stop.
            // Manual, level-only and soft-preview captures keep their own limits.
            if (auto && vad != null && onset >= 0 && agrees != null && preview != null
                    && pause.defer(count,last,preview.get())) return false;
            return !held.getAsBoolean();
        }

        float[] samples() {
            if (vad != null && count > 0) detectSpeech(true);
            if (onset < 0) return EMPTY;
            // The final VAD flush can itself discover a resumed syllable.
            return last == checkedUntil ? checked : clip();
        }

        void retainLead(){
            if(count<2*RATE)return;
            // Drop one second in whole 512-sample Silero windows, leaving
            // the unprocessed edge, DC filter and VAD history intact.
            int drop=RATE/window.length*window.length;
            count-=drop;
            System.arraycopy(data,drop,data,0,count);
            if(vad!=null)processed-=drop;
            firstSound=Math.max(-1,firstSound-drop);
        }

        int leadStart(){
            int from = Math.max(0, onset - (vad == null ? 18 : 34) * FRAME);
            // A short first word and a pause can precede the first positive
            // Silero window. Recover the audible lead only near the beginning,
            // never seconds of unrelated room noise from later in a recording.
            if(vad!=null&&firstSound>=0&&onset<=RATE*3/2)
                from=Math.min(from,Math.max(0,firstSound-6*FRAME));
            return from;
        }

        private float[] clip() {
            int from=leadStart();
            // Keep a quiet trailing word for the more accurate second pass. These frames
            // are already in the buffer, so this does not delay the microphone endpoint.
            int end = Math.min(count, last + 20 * FRAME);
            // If speech starts on frame one, supply the missing quiet margins for SenseVoice.
            int lead = from == 0 ? FRAME * 7 : 0;
            int tail = count - last < FRAME * 4 ? FRAME * 7 : 0;
            float[] out = new float[Math.max(4800, lead + end - from + tail)];
            System.arraycopy(data, from, out, lead, end - from);
            double sum = 0, peak = 0;
            for (float v : out) {
                sum += v * v;
                peak = Math.max(peak, Math.abs(v));
            }
            // One gain for the utterance, so silence between words is not pumped up.
            double gain = Math.min(48, Math.min(.94 / peak, .075 / Math.sqrt(sum / out.length)));
            for (int i = 0; i < out.length; i++) out[i] *= gain;
            return out;
        }
    }
}
