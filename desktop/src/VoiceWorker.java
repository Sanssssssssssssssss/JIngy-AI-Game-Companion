package cn.xiaojing.duo;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Isolated CPU synthesizer. Only anonymous pipes, never the profile, browser or audio device. */
final class VoiceWorker {
    private record Phrase(int id, String line, String mood, int intensity, int cut, String tail) {}
    private static final Phrase END = new Phrase(0, "", "", 0, 0, "");
    private final AtomicInteger active = new AtomicInteger();
    private final ArrayBlockingQueue<Phrase> pending = new ArrayBlockingQueue<>(1);
    private final DataOutputStream output = new DataOutputStream(new BufferedOutputStream(
            new FileOutputStream(FileDescriptor.out)));

    private void listen() {
        try (var input = new DataInputStream(new BufferedInputStream(System.in))) {
            for (;;) {
                int id = input.readInt();
                if (id == 0) break;
                if (id < 0) {
                    active.compareAndSet(-id, 0);
                    continue;
                }
                var phrase = new Phrase(id, input.readUTF(), input.readUTF(), input.readInt(),
                        input.readInt(), input.readUTF());
                active.set(id);
                pending.clear();
                pending.add(phrase);
            }
        } catch (IOException disconnected) {
            // EOF retires both the current and any pending synthesis.
        } finally {
            active.set(0);
            pending.clear();
            pending.add(END);
        }
    }

    // Fixed big-endian header. Positive lengths are little-endian signed PCM,
    // zero completes the utterance and -1 abandons it.
    private void send(int id, int rate, int size, byte[] pcm) {
        try {
            output.writeInt(id);
            output.writeInt(rate);
            output.writeInt(size);
            if (size > 0) output.write(pcm);
            output.flush();
        } catch (IOException lost) { throw new UncheckedIOException(lost); }
    }

    private void synthesize(HojoVoice engine, Phrase p) {
        int rate = VoiceCurve.playbackRate(HojoVoice.RATE, true, p.mood);
        var curve = new VoiceCurve(rate, .78f, p.mood, p.line, false, p.intensity, p.cut, p.tail);
        class Stream implements Consumer<float[]> {
            final float[] samples = new float[HojoVoice.RATE * 22];
            int count, sent;
            public void accept(float[] block) {
                if (active.get() != p.id) return;
                count = curve.append(block, samples, count);
                if (sent == 0) sent = VoiceCurve.start(samples, count, rate);
                // end() scans up to 500 ms and keeps 175 ms past the last
                // audible sample. Never release a tail that might still shrink.
                publish(count - rate * 325 / 1000 - 2);
            }
            void publish(int end) {
                if (active.get() != p.id || end <= sent) return;
                var pcm = ByteBuffer.allocate(2 * (end - sent)).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = sent; i < end; i++) {
                    if (!Float.isFinite(samples[i])) throw new IllegalStateException();
                    pcm.putShort((short) Math.round(samples[i] * 32767f));
                }
                if (active.get() == p.id) send(p.id, rate, pcm.position(), pcm.array());
                sent = end;
            }
        }
        var stream = new Stream();
        try {
            engine.stream(VoiceCurve.prompt(p.line), 104, () -> active.get() == p.id, stream, p.line.length() >= 36);
            if (active.get() == p.id) {
                stream.publish(VoiceCurve.end(stream.samples, stream.count, rate));
                send(p.id, rate, 0, null);
            }
        } catch (UncheckedIOException lost) { throw lost; }
        catch (Exception failed) { send(p.id, rate, -1, null); }
        finally { active.compareAndSet(p.id, 0); }
    }

    private void run(Path models) throws Exception {
        var commands = new Thread(this::listen, "voice-control");
        commands.setDaemon(true);
        commands.start();
        try (var engine = new HojoVoice(name -> {
            Path path = models.resolve(name);
            if (!path.toRealPath().equals(path) || !models.equals(path.getParent())) throw new IOException();
            try (var input = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                return input.map(FileChannel.MapMode.READ_ONLY, 0, input.size());
            }
        }, 3)) {
            for (;;) {
                Phrase next = pending.take();
                if (next == END) return;
                if (active.get() == next.id) synthesize(engine, next);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        new VoiceWorker().run(Path.of(args[0]).toRealPath());
    }
}
