package cn.xiaojing.duo;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.NoiseSuppressor;

import java.io.IOException;

/** The production capture source. Only the capture worker opens and releases the device. */
final class Recorder implements AutoCloseable {
    static boolean sharing(Context c){return GameReader.active() || GameProjection.active();}
    static long revision(Context c){return GameReader.active()?GameReader.version():GameProjection.version();}
    static GameProjection.Frame capture(Context c){return GameReader.active()?GameReader.frame():GameProjection.frame();}
    static byte[] image(Context context, GameProjection.Frame frame, boolean watching) {
        return watching && frame != null ? frame.jpeg : null;
    }

    private final AudioRecord input;
    private AudioEffect noise, echo;
    private volatile boolean stopped;

    Recorder(Context context, int rate) {
        int mono = AudioFormat.CHANNEL_IN_MONO, pcm = AudioFormat.ENCODING_PCM_16BIT;
        int size = Math.max(rate, AudioRecord.getMinBufferSize(rate, mono, pcm));
        input = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, mono, pcm, size);
    }

    void start() throws IOException {
        if (input.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("话筒没连上。");
        noise = effect(input.getAudioSessionId(), false);
        echo = effect(input.getAudioSessionId(), true);
        input.startRecording();
    }

    private static AudioEffect effect(int session, boolean echo) {
        AudioEffect fx = null;
        try {
            fx = echo ? AcousticEchoCanceler.create(session) : NoiseSuppressor.create(session);
            if (fx != null) fx.setEnabled(true);
        } catch (RuntimeException ignored) {}
        return fx;
    }

    int read(short[] frame) throws IOException {
        int n = input.read(frame, 0, frame.length);
        if (n < 0 && !stopped) throw new IOException("录音被系统打断了。");
        return n;
    }

    synchronized void stop() {
        if (stopped) return;
        stopped = true;
        try { input.stop(); } catch (IllegalStateException ignored) {}
    }

    @Override public synchronized void close() {
        stopped = true;
        try {
            if (echo != null) echo.release();
        } finally {
            try { if (noise != null) noise.release(); }
            finally { input.release(); }
        }
    }
}
