package cn.xiaojing.duo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** A one-window, loopback-only host. No credential or private file is a web resource. */
final class DesktopServer implements AutoCloseable {
    private final HttpServer http;
    private final ExecutorService workers = Executors.newFixedThreadPool(10);
    private final String host, launch = secret(), session = secret();
    private final AtomicBoolean entered = new AtomicBoolean(), polling = new AtomicBoolean();
    private final BlockingQueue<JSONObject> events = new ArrayBlockingQueue<>(8);
    private final CountDownLatch done = new CountDownLatch(1);
    private final Path site;
    private final AiriSession airi;
    private final DesktopDialogue dialogue;
    private volatile long seen = System.nanoTime();

    DesktopServer(DesktopHost app, Path site, boolean configured) throws IOException {
        this.site = site.toRealPath();
        airi = new AiriSession((method, args) -> {
            var event = new JSONObject().put("method", method).put("args", args);
            if (!events.offer(event)) { events.clear(); events.offer(event); }
        });
        dialogue = new DesktopDialogue(app, airi, configured, (id, line) ->
                events.offer(new JSONObject().put("method","progress").put("id",id).put("line",line)));
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        host = "127.0.0.1:" + http.getAddress().getPort();
        http.setExecutor(workers);
        http.createContext("/", this::handle);
    }

    private static String secret() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    String begin() {
        http.start();
        return "http://" + host + "/#" + launch;
    }

    void await() throws InterruptedException {
        while (!done.await(2, TimeUnit.SECONDS)) {
            if (System.nanoTime() - seen > TimeUnit.SECONDS.toNanos(80)) break;
        }
    }

    @Override public void close() throws IOException {
        done.countDown();
        airi.loaded = false;
        events.offer(new JSONObject());
        try { dialogue.close(); }
        finally {
            http.stop(0);
            workers.shutdownNow();
            try { workers.awaitTermination(4, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            var h = ex.getResponseHeaders();
            h.set("Cache-Control", "no-store");
            h.set("X-Content-Type-Options", "nosniff");
            h.set("Referrer-Policy", "no-referrer");
            h.set("Cross-Origin-Resource-Policy", "same-origin");
            h.set("Permissions-Policy", "camera=(), microphone=(), display-capture=(self)");
            h.set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; "
                + "form-action 'none'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
                + "script-src 'self'; media-src 'self' blob:; connect-src 'self'");
            var headers = ex.getRequestHeaders();
            String path = ex.getRequestURI().getRawPath();
            if (!host.equals(headers.getFirst("Host")) || ex.getRequestURI().isAbsolute()) {
                ex.sendResponseHeaders(403, -1);
                return;
            }
            if ("GET".equals(ex.getRequestMethod())) {
                resource(ex, path);
                return;
            }
            boolean opening = "/api/open".equals(path);
            if (!path.startsWith("/api/") || !"POST".equals(ex.getRequestMethod())
                    || !("http://" + host).equals(headers.getFirst("Origin"))
                    || !"application/json".equals(headers.getFirst("Content-Type"))
                    || !(opening ? launch : session).equals(headers.getFirst("X-JIngy"))
                    || !(opening || entered.get()) || done.getCount() == 0) {
                ex.sendResponseHeaders(403, -1);
                return;
            }
            // A step may carry a long multilingual transcript and tool results.
            int limit = "/api/agentStep".equals(path) ? 4_800_000 : 800_000;
            byte[] input = ex.getRequestBody().readNBytes(limit + 1);
            if (input.length > limit) { ex.sendResponseHeaders(413, -1); return; }
            JSONObject result;
            int status = 200;
            try {
                var data = new JSONObject(new String(input, UTF_8));
                if (opening && !entered.compareAndSet(false, true)) {
                    ex.sendResponseHeaders(403, -1);
                    return;
                }
                seen = System.nanoTime();
                if ("/api/voice".equals(path)) {
                    if (data.length() != 2) throw new IllegalArgumentException();
                    try (var clip = dialogue.voice(number(data), field(data, "ticket", 128))) {
                        // Wait for actual PCM before committing a binary response.
                        byte[] block = clip.next();
                        h.set("Content-Type", "application/octet-stream");
                        h.set("X-JIngy-Rate", Integer.toString(clip.rate()));
                        ex.sendResponseHeaders(200, 0);
                        var stream = ex.getResponseBody();
                        do {
                            stream.write(block);
                            stream.flush();
                        } while ((block = clip.next()) != null);
                    }
                    return;
                }
                result = call(path.substring(5), data);
            } catch (IllegalArgumentException | JSONException invalid) {
                status = 400;
                result = new JSONObject().put("error", "这段内容没读全，请重新选一下。");
            } catch (Exception unavailable) {
                if (ex.getResponseCode() >= 0) return; // Interrupted stream, never append JSON to PCM.
                status = 409;
                result = new JSONObject().put("error", unavailable instanceof PocketAgent.Notice
                    ? PocketAgent.publicMessage(unavailable) : "这句没接上，你的话还在。");
                if ("/api/voice".equals(path) && !dialogue.voiceAvailable())
                    result = new JSONObject().put("error", "本地朗读暂不可用。").put("voice", false);
            }
            byte[] body = result.toString().getBytes(UTF_8);
            h.set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(status, body.length);
            ex.getResponseBody().write(body);
            if ("/api/close".equals(path)) done.countDown();
        }
    }

    private void resource(HttpExchange ex, String path) throws IOException {
        if ("/".equals(path)) path = "/index.html";
        if (!path.matches("/(?:index\\.html|(?:desktop/)?[a-z0-9_-]+\\.(?:css|js)|(?:portraits|collection)/[a-z0-9_-]+\\.webp)")) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        Path file = site.resolve(path.substring(1));
        if (!Files.isRegularFile(file) || !file.toRealPath().equals(file)) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        String mime = switch (path.substring(path.lastIndexOf('.') + 1)) {
            case "webp" -> "image/webp";
            case "js" -> "text/javascript; charset=utf-8";
            case "css" -> "text/css; charset=utf-8";
            default -> "text/html; charset=utf-8";
        };
        ex.getResponseHeaders().set("Content-Type", mime);
        ex.sendResponseHeaders(200, Files.size(file));
        Files.copy(file, ex.getResponseBody());
    }

    private static String field(JSONObject data, String key, int limit) {
        String value = data.getString(key);
        if (value.length() > limit || value.indexOf(0) >= 0) throw new IllegalArgumentException();
        return value;
    }

    private static int number(JSONObject data) {
        if (!(data.get("id") instanceof Integer id) || id <= 0) throw new IllegalArgumentException();
        return id;
    }

    static byte[] image(String encoded) {
        if (encoded.isEmpty()) return null;
        byte[] raw = Base64.getDecoder().decode(encoded);
        if (raw.length < 8 || raw[0] != -1 || raw[1] != -40 || raw[raw.length-2] != -1 || raw[raw.length-1] != -39)
            throw new IllegalArgumentException();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(raw))) {
            var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
            try {
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || Math.max(w,h) > 720) throw new IllegalArgumentException();
                reader.read(0).flush();
                return raw;
            } finally { reader.dispose(); }
        } catch (IOException badImage) { throw new IllegalArgumentException(); }
    }

    private JSONObject call(String method, JSONObject data) throws Exception {
        switch (method) {
            case "open": return new JSONObject().put("session", session);
            case "start": return dialogue.start();
            case "select": return dialogue.select(field(data, "title", 56));
            case "look": dialogue.look(field(data, "skin", 64), field(data, "room", 64)); break;
            case "ask": return dialogue.ask(number(data), field(data,"question",240),
                    image(field(data,"jpeg",780000)), Boolean.TRUE.equals(data.opt("voice")));
            case "cancel": dialogue.cancel(number(data)); break;
            case "stopVoice":
                boolean release = Boolean.TRUE.equals(data.opt("release"));
                if (data.length() != (release ? 2 : 1)) throw new IllegalArgumentException();
                dialogue.stopVoice(number(data), release);
                break;
            case "shown":
                if (!dialogue.shown(number(data), field(data,"ticket",128))) throw new IOException();
                // A worker can exit after the previous audio response already sent its headers.
                return new JSONObject().put("voice", dialogue.voiceAvailable());
            case "events":
                if (!polling.compareAndSet(false, true)) throw new IllegalArgumentException();
                try {
                    airi.loaded = true;
                    JSONObject next = events.poll(12, TimeUnit.SECONDS);
                    if (next != null) return next;
                } finally { polling.set(false); }
                break;
            case "agentStep":
                if (!(data.get("seq") instanceof Integer seq) || seq <= 0) throw new IllegalArgumentException();
                airi.accept(number(data), seq, field(data, "data", 1_200_000));
                break;
            case "close": break;
            default: throw new IllegalArgumentException();
        }
        return new JSONObject();
    }

    public static void main(String[] args) {
        try {
            if (args.length != 2) throw new IOException();
            // A private pipe from the launcher. An empty line opens wardrobe preview.
            String key = new BufferedReader(new InputStreamReader(System.in, UTF_8)).readLine();
            if (key == null) throw new IOException();
            Provider provider = key.isEmpty() ? null : Provider.command(key);
            Path site = Path.of(args[0]);
            try (var app = new DesktopHost(Path.of(args[1]), site, provider);
                 var server = new DesktopServer(app, site, provider != null)) {
                System.out.println(server.begin());
                System.out.flush();
                server.await();
            }
        } catch (Exception unavailable) {
            System.err.println("小鲸没能启动，请检查窗口是否已打开、密钥和数据目录。");
            System.exit(1);
        }
    }
}
