package cn.xiaojing.duo;

import java.util.ArrayDeque;

/** Replay permission and route changes with synthetic 20 ms mono frames. */
public final class GuardReplay {
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("duplex lifecycle");
    }

    public static void main(String[] args) {
        ArrayDeque<byte[]> ring = new ArrayDeque<>();
        DuplexGuard guard = new DuplexGuard(new DuplexGuard.Sink() {
            public void reset() { ring.clear(); }
            public void pcm(byte[] frame) { ring.addLast(frame); }
        });
        byte[] frame = new byte[640];
        Runnable stale = () -> { throw new AssertionError("old reply revived"); };
        check(!guard.pcm(0, frame));
        check(guard.trial(false, true, true) == 0);
        check(guard.trial(true, false, true) == 0);
        check(guard.press(false) == 0);
        long trial = guard.trial(true, true, true);
        check(!guard.pcm(trial, new byte[639]));
        check(guard.pcm(trial, frame));
        frame[0] = 42;
        check(ring.getFirst()[0] == 0);

        // A speaker route without reference suppresses all automatic input.
        check(guard.trial(true, true, false) == 0 && ring.isEmpty());
        check(!guard.callback(trial, stale) && !guard.pcm(trial, frame));
        check(!guard.pcm(0, frame));
        long manual = guard.press(true);
        check(!guard.pcm(trial, frame) && guard.pcm(manual, frame));
        check(guard.callback(manual, ring::clear));
        guard.release(manual);
        check(!guard.callback(manual, stale) && !guard.pcm(manual, frame));

        long retry = guard.trial(true, true, true);
        guard.release(manual);
        check(!guard.callback(trial, stale) && guard.pcm(retry, frame));
        guard.stop();
        check(ring.isEmpty() && !guard.callback(retry, stale));
        System.out.println("PASS daily, explicit trial, route loss, press, release, stale PCM and callbacks");
    }
}
