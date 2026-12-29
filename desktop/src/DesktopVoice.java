package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.*;
import static java.util.concurrent.TimeUnit.SECONDS;

/** One confirmed utterance per turn. No dialogue or HTTP lock is held across pipe I/O. */
final class DesktopVoice implements AutoCloseable {
    private record Line(int id, String ticket, String text, String mood, int intensity, int cut, String tail) {}
    private static final byte[] END = new byte[0];
    private final String root = System.getProperty("jingy.voice", "");
    private volatile boolean enabled = !root.isEmpty();
    private Line permitted;
    private volatile Clip current;
    private volatile Process child;
    private DataOutputStream stdin;
    private int sent;
    // Reconcile only the latest state. Do not accumulate cancelled speech while
    // the worker JVM is loading or its control pipe is busy.
    private final ExecutorService writer = new ThreadPoolExecutor(1, 1, 0, SECONDS, new ArrayBlockingQueue<>(1),
            task -> daemon(task, "voice-control"), new ThreadPoolExecutor.DiscardOldestPolicy());

    private static Thread daemon(Runnable task, String name) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        return t;
    }

    boolean enabled() { return enabled; }

    // Loading the engine carries no text and grants no right to read a reply.
    synchronized void warm() {
        if (enabled && child == null && current == null) writer.execute(() -> update(true));
    }

    synchronized void confirm(int id, String ticket, PocketAgent.Turn answer) {
        if (!enabled) return;
        int split = answer.spoken.indexOf('|');
        String text = answer.spoken.substring(split + 1);
        // Longer Android turns switch to another engine, absent on desktop.
        if (text.isBlank() || text.length() > 90) return;
        Performance act = answer.performance;
        var beat = act.beats.optJSONObject(act.beats.length() - 1);
        permitted = new Line(id, ticket, text, answer.spoken.substring(0, split), act.intensity,
                beat == null ? 0 : beat.optInt("at"), beat == null ? "" : beat.optString("mood"));
    }

    synchronized Clip claim(int id, String ticket) throws IOException {
        if (!enabled || permitted == null || permitted.id != id || !permitted.ticket.equals(ticket))
            throw new IOException();
        Clip clip = new Clip(permitted);
        permitted = null;
        current = clip;
        writer.execute(() -> update(false));
        return clip;
    }

    synchronized void stop(int id) {
        if (permitted != null && permitted.id == id) permitted = null;
        if (current != null && current.line.id == id) {
            current.abort();
            current = null;
            writer.execute(() -> update(false));
        }
    }

    synchronized void reset() {
        permitted = null;
        if (current != null) stop(current.line.id);
    }

    final class Clip implements AutoCloseable {
        private final Line line;
        // Hojo produces fewer than 32 blocks per utterance. Limit both the
        // message count and total samples independently of the native worker.
        private final BlockingQueue<byte[]> blocks = new ArrayBlockingQueue<>(40);
        private volatile boolean aborted;
        private int bytes;
        private int rate;
        private boolean first = true;
        private final long deadline = System.nanoTime() + SECONDS.toNanos(32);

        private Clip(Line line) { this.line = line; }
        int rate() { return rate; }
        private void abort() {
            aborted = true;
            blocks.clear();
            blocks.offer(END);
        }
        private void accept(int hz, byte[] block) {
            if (aborted) return;
            if (rate == 0) rate = hz;
            bytes += block.length;
            if (hz != rate || bytes > 2 * 24000 * 22 || !blocks.offer(block)) abort();
        }
        byte[] next() throws IOException {
            try {
                long wait = Math.min(deadline - System.nanoTime(), SECONDS.toNanos(first ? 8 : 4));
                byte[] data = blocks.poll(wait, TimeUnit.NANOSECONDS);
                if (aborted || current != this || data == null || (data == END && first))
                    throw new InterruptedIOException();
                first = false;
                return data == END ? null : data;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        }
        @Override public void close() { stop(line.id); }
    }

    // ONNX extracts native libraries on startup. A force-stopped worker cannot
    // delete them itself. Reclaim its private directory after the OS unloads it.
    private static void cleanup(Path scratch) {
        try (var files = Files.walk(scratch)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
        } catch (IOException ignored) { /* The launcher also removes the session directory. */ }
    }

    private void launch() throws IOException {
        Path dir = Path.of(root);
        Path tmp = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath();
        String exe = File.separatorChar == '\\' ? "java.exe" : "java";
        String cp = tmp.resolve("voice") + File.pathSeparator + dir.resolve("onnxruntime-1.32.0.jar");
        Path scratch = Files.createTempDirectory(tmp, "speech-");
        var build = new ProcessBuilder(dir.resolve("jre/bin").resolve(exe).toString(), "-XX:-UsePerfData",
                "-Djava.io.tmpdir=" + scratch, "-Duser.home=" + scratch, "-Dfile.encoding=UTF-8", "-cp", cp,
                "cn.xiaojing.duo.VoiceWorker", dir.resolve("models").toString())
                .directory(scratch.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        var env = build.environment();
        env.clear();
        String win = System.getenv("SystemRoot");
        if (win != null) {
            env.put("SystemRoot", win);
            env.put("PATH", Path.of(win, "System32").toString());
        }
        for (String key : new String[]{"TEMP", "TMP", "TMPDIR"}) env.put(key, scratch.toString());
        Process process;
        try { process = build.start(); }
        catch (IOException | RuntimeException failed) { cleanup(scratch); throw failed; }
        process.onExit().thenRunAsync(() -> cleanup(scratch));
        child = process;
        if (!enabled) {
            process.destroyForcibly();
            throw new IOException();
        }
        stdin = new DataOutputStream(new BufferedOutputStream(process.getOutputStream()));
        daemon(() -> read(process), "voice-pcm").start();
    }

    private void update(boolean warm) {
        if (!enabled) return;
        try {
            Clip clip = current;
            if ((warm || clip != null) && child == null) launch();
            if (clip == null) {
                if (sent == 0) return;
                stdin.writeInt(-sent);
                sent = 0;
            } else {
                Line line = clip.line;
                if (line.id == sent) return;
                sent = line.id;
                stdin.writeInt(sent);
                stdin.writeUTF(line.text);
                stdin.writeUTF(line.mood);
                stdin.writeInt(line.intensity);
                stdin.writeInt(line.cut);
                stdin.writeUTF(line.tail);
            }
            stdin.flush();
        } catch (IOException | RuntimeException failed) { close(); }
    }

    private void read(Process process) {
        try (var input = new DataInputStream(new BufferedInputStream(process.getInputStream()))) {
            while (enabled) {
                int id = input.readInt(), rate = input.readInt(), size = input.readInt();
                if (id <= 0 || rate < 22000 || rate > 26000 || size < -1 || size > 131072 ||
                        (size > 0 && size % 2 != 0)) throw new IOException();
                byte[] block = size <= 0 ? END : new byte[size];
                if (size > 0) input.readFully(block);
                Clip clip = current;
                if (clip == null || clip.line.id != id) continue;
                if (size < 0) clip.abort();
                else clip.accept(rate, block);
            }
        } catch (IOException lost) { /* Unavailable until the next desktop launch. */ }
        finally { close(); }
    }

    @Override public void close() {
        synchronized (this) {
            if (!enabled) return;
            enabled = false;
            permitted = null;
            if (current != null) current.abort();
            current = null;
        }
        writer.shutdownNow();
        Process process = child;
        if (process != null) process.destroyForcibly();
    }
}
