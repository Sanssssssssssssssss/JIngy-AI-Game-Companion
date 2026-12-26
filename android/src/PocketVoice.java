package cn.xiaojing.duo;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.IOException;

/** Local Mandarin speech. Call load, recognition and synthesis on worker threads. */
public final class PocketVoice implements AutoCloseable {
    private static final String ASR = "speech/sense/";
    private static final String SUXIN = "speech/suxin/";
    private static final int OUTPUT_HZ = 22050;
    private static final int DEFAULT_VOICE = 102;
    private final SharedPreferences preferences;
    private final AssetManager assets;
    private final Object asrLock = new Object();
    private OfflineRecognizer recognizer;
    private OfflineTts voice;
    private boolean aishellLoaded;
    private volatile boolean closed;

    public PocketVoice(Context context) {
        Context app = context.getApplicationContext();
        preferences = app.getSharedPreferences("voice", Context.MODE_PRIVATE);
        assets = app.getAssets();
    }

    /** Only fixed reason codes leave the recognizer, never text, samples or native messages. */
    public static final class AsrFailure extends Exception {
        public final String reason;
        private AsrFailure(String reason) { super(reason); this.reason = reason; }
    }

    /** May run alongside recording or TTS. A failed warm-up is retried when decoding. */
    public void prepareAsr() {
        synchronized (asrLock) {
            if (closed || recognizer != null) return;
            OfflineSenseVoiceModelConfig sense = new OfflineSenseVoiceModelConfig();
            sense.setModel(ASR + "model.int8.onnx");
            sense.setLanguage("zh");
            sense.setUseInverseTextNormalization(true);
            OfflineModelConfig model = new OfflineModelConfig();
            model.setSenseVoice(sense);
            model.setTokens(ASR + "tokens.txt");
            model.setNumThreads(3);
            model.setProvider("cpu");
            model.setDebug(false);
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            config.setModelConfig(model);
            config.setFeatConfig(new FeatureConfig(16000, 80, 0.0f));
            config.setDecodingMethod("greedy_search");
            recognizer = new OfflineRecognizer(assets, config);
        }
    }

    public String recognize(float[] pcm16k) throws AsrFailure {
        if (pcm16k == null || pcm16k.length == 0) throw new AsrFailure("NO_AUDIO");
        synchronized (asrLock) {
            try {
                prepareAsr();
                if (closed) throw new AsrFailure("CLOSED");
                return decode(pcm16k);
            } catch (LinkageError failure) {
                throw new AsrFailure("JNI");
            } catch (RuntimeException failure) {
                throw new AsrFailure(recognizer == null ? "LOAD" : "DECODE");
            }
        }
    }

    private String decode(float[] pcm16k) throws AsrFailure {
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(forDecode(pcm16k), 16000);
            recognizer.decode(stream);
            com.k2fsa.sherpa.onnx.OfflineRecognizerResult result = recognizer.getResult(stream);
            String text = result.getText().trim();
            if (text.isEmpty()) throw new AsrFailure("NO_WORDS");
            String event = result.getEvent();
            if ("<|BGM|>".equals(event) || "<|Applause|>".equals(event) || "<|Noise|>".equals(event))
                throw new AsrFailure("NON_SPEECH");
            // SenseVoice can emit a solitary full stop for steady noise.
            for (int i = 0; i < text.length(); i++)
                if (Character.isLetterOrDigit(text.codePointAt(i))) return text;
            throw new AsrFailure("PUNCTUATION");
        } finally {
            stream.release();
        }
    }

    // Keep live audio intact. Long manual pauses can contain seconds of muted PCM.
    private static float[] forDecode(float[] audio) {
        if (audio.length < 4 * 16000) return audio;
        int quiet = 0, kept = 0;
        float[] copy = null;
        for (float sample : audio) {
            quiet = Math.abs(sample) < .00005f ? quiet + 1 : 0;
            if (quiet > 16000) {
                if (copy == null) copy = audio.clone();
                continue;
            }
            if (copy != null) copy[kept] = sample;
            kept++;
        }
        return copy == null ? audio : java.util.Arrays.copyOf(copy, kept);
    }

    private static int speaker(int tone) {
        switch (tone) {
            case 106: return 52;   // SSB0502
            case 107: return 98;   // SSB1956
            case 108: return 166;  // SSB1392
            default: return -1;    // Suxin, including the long-text fallback.
        }
    }

    /** Warm the local VITS engine without opening the microphone or playing audio. */
    public void prepare() { prepare(preferences.getInt("speaker", DEFAULT_VOICE)); }

    public synchronized void prepare(int tone) {
        boolean aishell = speaker(tone) >= 0;
        if (closed || (voice != null && aishellLoaded == aishell)) return;
        releaseTts();
        OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
        vits.setModel(SUXIN + (aishell ? "aishell3.onnx" : "suxin.onnx"));
        vits.setTokens(SUXIN + "tokens.txt");
        vits.setLexicon(SUXIN + "lexicon.txt");
        vits.setNoiseScale(.18f);
        vits.setNoiseScaleW(.10f);
        OfflineTtsModelConfig model = new OfflineTtsModelConfig();
        model.setVits(vits);
        model.setNumThreads(3);
        model.setProvider("cpu");
        model.setDebug(false);
        OfflineTtsConfig config = new OfflineTtsConfig();
        config.setModel(model);
        config.setRuleFsts(SUXIN+"phone.fst,"+SUXIN+"date.fst,"+SUXIN+"number.fst");
        config.setMaxNumSentences(1);
        config.setSilenceScale(0.45f);
        voice = new OfflineTts(assets, config);
        aishellLoaded = aishell;
    }

    public float[] synthesize(String text) throws Exception {
        return synthesize(text, "");
    }

    public float[] synthesize(String text, String mood) throws Exception {
        return synthesize(text, mood, preferences.getInt("speaker", DEFAULT_VOICE));
    }

    public synchronized float[] synthesize(String text, String mood, int tone) throws Exception {
        if (closed) throw new IllegalStateException("语音服务已关闭");
        if (text == null || text.trim().isEmpty()) return new float[0];
        prepare(tone);
        if (closed) return new float[0];
        int sid = speaker(tone);
        float speed = sid < 0 ? 1.025f : tone == 108 ? 1.00f : 1.04f;
        if ("开心".equals(mood)) speed += .05f;
        else if ("关心".equals(mood)) speed -= .065f;
        else if ("思考".equals(mood)) speed -= .04f;
        GeneratedAudio audio = voice.generate(text.trim(), Math.max(0, sid), speed);
        if (closed) return new float[0];
        if (audio.getSampleRate() != OUTPUT_HZ || audio.getSamples().length == 0)
            throw new IOException("本地语音合成没有生成有效音频");
        return audio.getSamples();
    }

    public int sampleRate() { return OUTPUT_HZ; }
    public int sampleRate(int tone) { return OUTPUT_HZ; }

    public synchronized void releaseTts() {
        if (voice != null) { voice.release(); voice = null; }
    }

    @Override public void close() {
        closed = true;
        synchronized (asrLock) {
            if (recognizer != null) { recognizer.release(); recognizer = null; }
        }
        releaseTts();
    }
}
