package cn.xiaojing.duo;

import android.content.Context;
import android.content.res.AssetManager;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** One microphone producer. All JNI calls and partial callbacks run on one worker. */
public final class LiveDraft implements AutoCloseable {
    private static final int RATE = 16000;
    private static final int BATCH = RATE / 25; // 40 ms, two capture frames
    private static final float[] TAIL = new float[RATE * 3 / 5];
    private static final String DIR = "speech/stream/";
    private final AssetManager assets;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "whale-draft"));
    private OnlineRecognizer recognizer;
    private volatile Session current;
    private boolean closed;

    private static final class Session {
        final Consumer<String> partial;
        final CompletableFuture<String> result = new CompletableFuture<>();
        final float[] batch = new float[BATCH];
        int used, samples;
        volatile boolean finishing;
        // Owned exclusively by the decoder worker.
        OnlineStream stream;
        volatile String last = "";

        Session(Consumer<String> callback) { partial = callback; }

        void release() {
            OnlineStream old = stream;
            stream = null;
            if (old != null) old.release();
        }
    }

    public LiveDraft(Context context) {
        assets = context.getApplicationContext().getAssets();
    }

    private OnlineRecognizer load() {
        OnlineModelConfig model = new OnlineModelConfig();
        model.setZipformer2Ctc(new OnlineZipformer2CtcModelConfig(DIR + "model.int8.onnx"));
        model.setTokens(DIR + "tokens.txt");
        model.setNumThreads(1);
        model.setProvider("cpu");
        model.setDebug(false);
        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.setFeatConfig(new FeatureConfig(RATE, 80, 0.0f));
        config.setModelConfig(model);
        config.setDecodingMethod("greedy_search");
        config.setEnableEndpoint(false);
        return new OnlineRecognizer(assets, config);
    }

    public synchronized void prepare() {
        if(closed)return;
        worker.execute(()->{
            try { if(recognizer==null)recognizer=load(); }
            catch(RuntimeException | LinkageError ignored) { /* Retry on first use. */ }
        });
    }

    public synchronized void begin(Consumer<String> onPartial) {
        if (closed) return;
        cancel();
        Session s = new Session(onPartial);
        current = s;
        worker.execute(() -> {
            if (current != s) return;
            try {
                if (recognizer == null) recognizer = load();
                if (current == s) s.stream = recognizer.createStream("");
            } catch (RuntimeException | LinkageError e) {
                s.result.complete("");
            }
        });
    }

    /** Accept normalized mono PCM. The recorder can reuse its buffer on return. */
    public synchronized void add(float[] raw16k) {
        Session s = current;
        if (s == null || s.finishing || s.result.isDone() || raw16k == null) return;
        // Match the recorder's 30-second limit, even if model loading stalls.
        int available = Math.min(raw16k.length, RATE * 30 - s.samples);
        for (int at = 0; at < available; ) {
            int n = Math.min(BATCH - s.used, available - at);
            System.arraycopy(raw16k, at, s.batch, s.used, n);
            at += n;
            s.used += n;
            s.samples += n;
            if (s.used == BATCH) enqueue(s, false);
        }
    }

    private void enqueue(Session s, boolean last) {
        float[] audio = Arrays.copyOf(s.batch, s.used);
        s.used = 0;
        worker.execute(() -> {
            if (current != s || s.result.isDone()) return;
            try {
                if (audio.length != 0) s.stream.acceptWaveform(audio, RATE);
                if (last) {
                    s.stream.acceptWaveform(TAIL, RATE);
                    s.stream.inputFinished();
                }
                boolean changed = false;
                while (current == s && recognizer.isReady(s.stream)) {
                    recognizer.decode(s.stream);
                    changed = true;
                }
                if (current != s || (!changed && !last)) return;
                String text = recognizer.getResult(s.stream).getText().trim();
                boolean useful=text.codePoints().anyMatch(Character::isLetterOrDigit);
                if (last) {
                    // The previous hypothesis may have arrived before voice detection or
                    // while the recorder was stopping. Let the editor compare both drafts
                    // when flushing shortens it. The microphone's speech gate still applies.
                    if (useful && text.length() < s.last.length() && current == s && s.partial != null)
                        s.partial.accept(s.last);
                    // An empty flush has no final vote. finishReading can
                    // still return the preview for a manual correction.
                    s.result.complete(useful ? text : "");
                } else if (useful && !text.equals(s.last)) {
                    s.last = text;
                    if (current == s && !s.finishing && s.partial != null) s.partial.accept(text);
                }
            } catch (RuntimeException | LinkageError e) {
                s.result.complete("");
            }
        });
    }

    public synchronized void endInput() {
        Session s=current;
        if(s==null || s.finishing)return;
        s.finishing=true;
        if(s.samples==0)s.result.complete("");
        else if(!s.result.isDone())enqueue(s,true);
    }

    /** The fallback can wait longer than the optional second candidate. */
    String preview() {
        Session s=current;
        return s==null||s.finishing?"":s.last;
    }
    public String finish() { return finish(1200); }

    static final class Reading {
        final String text;
        final boolean complete;
        Reading(String text, boolean complete) { this.text = text; this.complete = complete; }
    }

    String finish(int timeoutMs) { return finishReading(timeoutMs).text; }

    Reading finishReading(int timeoutMs) {
        Session s;
        synchronized(this){
            endInput();
            s=current;
            if(s==null)return new Reading("", false);
        }
        String text = "";
        try {
            text = s.result.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
            // The editor may still have a useful partial.
        }
        synchronized (this) {
            if (current != s) return new Reading("", false);
            cancel();
            return text.isEmpty() ? new Reading(s.last, false) : new Reading(text, true);
        }
    }

    public synchronized void cancel() {
        Session s = current;
        if (s == null) return;
        current = null;
        s.result.complete("");
        worker.execute(s::release);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        cancel();
        worker.execute(() -> {
            if (recognizer != null) recognizer.release();
            recognizer = null;
        });
        worker.shutdown();
    }
}
