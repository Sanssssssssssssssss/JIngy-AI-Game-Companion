package cn.xiaojing.duo;

/** Single audio owner. Only enqueue PCM and local actions inside these short callbacks. */
public final class DuplexGuard {
    public interface Sink {
        void reset();  // Stop capture, discard VAD, pre-roll, pending work and playback.
        void pcm(byte[] frame);
    }

    private final Sink sink;
    private long epoch;
    private boolean open;

    public DuplexGuard(Sink sink) { this.sink = sink; }

    /** Call on explicit entry. The route can be trusted only while it stays isolated. */
    public synchronized long trial(boolean micPermission, boolean consent, boolean isolated) {
        stop();
        open = micPermission && consent && isolated;
        return open ? epoch : 0;
    }

    /** Daily mode and unreferenced loudspeaker playback both require a fresh press. */
    public synchronized long press(boolean micPermission) {
        stop();
        open = micPermission;
        return open ? epoch : 0;
    }

    /** Ignore a late key-up from a previous push-to-talk session. */
    public synchronized void release(long token) {
        if (open && token == epoch) stop();
    }

    /** Mode change, lost route, permission loss, new video or activity pause. */
    public synchronized void stop() {
        ++epoch;
        open = false;
        sink.reset();
    }

    public synchronized boolean pcm(long token, byte[] frame) {
        if (!open || token != epoch || frame == null || frame.length != 640) return false;
        sink.pcm(frame.clone());
        return true;
    }

    public synchronized boolean callback(long token, Runnable apply) {
        if (!open || token != epoch) return false;
        apply.run();
        return true;
    }
}
