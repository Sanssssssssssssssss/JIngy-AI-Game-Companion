package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.security.cert.Certificate;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Synthetic provider, actual authenticated loopback and optional Hojo worker. Never plays or saves PCM. */
public final class DeskVoiceCheck {
    private static final String SHORT = "等一下，这局我也想玩。";
    private static final String LONG = "我刚才还以为那边只有一堵墙，结果你把灯点亮以后，才看清后头还有条小路，刚好能绕回桥那边。";
    private static volatile String reply = SHORT;
    private static volatile CountDownLatch gate;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void offline() {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            protected URLConnection openConnection(URL u) { throw new AssertionError(); }
            protected URLConnection openConnection(URL u, Proxy proxy) {
                check(proxy == Proxy.NO_PROXY && u.getHost().equals("test.invalid"));
                return new HttpsURLConnection(u) {
                    public void connect() {}
                    public void disconnect() {}
                    public boolean usingProxy() { return false; }
                    public String getCipherSuite() { return ""; }
                    public Certificate[] getLocalCertificates() { return null; }
                    public Certificate[] getServerCertificates() { return null; }
                    public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
                    public int getResponseCode() {
                        CountDownLatch blocked = gate;
                        try {
                            if (blocked != null) check(blocked.await(8, TimeUnit.SECONDS));
                        } catch (InterruptedException error) { throw new AssertionError(error); }
                        return 200;
                    }
                    public InputStream getInputStream() {
                        var answer = new JSONObject().put("line", reply).put("mood", "开心").put("seen", "");
                        var choice = new JSONObject().put("finish_reason", "stop")
                                .put("message", new JSONObject().put("content", answer.toString()));
                        var envelope = new JSONObject().put("model", "synthetic").put("choices", new JSONArray().put(choice));
                        return new ByteArrayInputStream(envelope.toString().getBytes(UTF_8));
                    }
                };
            }
        });
    }

    private final HttpClient http = HttpClient.newBuilder().proxy(ProxySelector.of(null))
            .version(HttpClient.Version.HTTP_1_1).build();
    private String origin, token;

    private HttpRequest request(String method, JSONObject data) {
        return HttpRequest.newBuilder(URI.create(origin + "/api/" + method)).timeout(Duration.ofSeconds(15))
                .header("X-JIngy", token).header("Origin", origin).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(data.toString())).build();
    }
    private JSONObject post(String method, JSONObject data, int status) throws Exception {
        var result = http.send(request(method, data), HttpResponse.BodyHandlers.ofString());
        if (result.statusCode() != status) throw new AssertionError(method + " status " + result.statusCode());
        if (status == 403) { check(result.body().isEmpty()); return null; }
        return new JSONObject(result.body());
    }
    private JSONObject ask(int id, String line) throws Exception {
        return ask(id, line, true);
    }
    private JSONObject ask(int id, String line, Boolean voice) throws Exception {
        reply = line;
        var body = new JSONObject().put("id", id).put("question", "一起走吗" + id + "？")
                .put("jpeg","").put("voice", voice);
        var pending = http.sendAsync(request("ask", body), HttpResponse.BodyHandlers.ofString());
        while (true) {
            var event = post("events", new JSONObject(), 200);
            String method = event.getString("method");
            var args = event.getJSONArray("args");
            var step = DeskDialogCheck.step(method, args);
            if (step == null) continue;
            post("agentStep", new JSONObject().put("id",args.getInt(0)).put("seq",method.equals("begin") ? 1 : 2)
                    .put("data",step.toString()), 200);
            if (method.equals("resume")) break;
        }
        var response = pending.get(5, TimeUnit.SECONDS);
        check(response.statusCode() == 200);
        var result = new JSONObject(response.body());
        check(result.getString("line").equals(line));
        return new JSONObject().put("id", id).put("ticket", result.getString("ticket"));
    }
    private void stop(int id) throws Exception {
        check(post("stopVoice", new JSONObject().put("id", id), 200).isEmpty());
    }
    private void mute(int id) throws Exception {
        check(post("stopVoice", new JSONObject().put("id", id).put("release", true), 200).isEmpty());
    }
    private static void retired(ProcessHandle worker) throws Exception {
        worker.onExit().get(4, TimeUnit.SECONDS);
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        for (int i = 0; i < 200; i++) {
            try (var dirs = Files.newDirectoryStream(tmp, "speech-*")) {
                if (!dirs.iterator().hasNext()) return;
            }
            Thread.sleep(15);
        }
        throw new AssertionError("Voice scratch directory remained after worker exit");
    }
    private InputStream stream(JSONObject ticket) throws Exception {
        var res = http.send(request("voice", ticket), HttpResponse.BodyHandlers.ofInputStream());
        check(res.statusCode() == 200);
        check(res.headers().firstValue("Content-Type").orElseThrow().equals("application/octet-stream"));
        check(res.headers().firstValue("X-JIngy-Rate").orElseThrow().equals("24600"));
        check(res.headers().firstValue("Cache-Control").orElseThrow().equals("no-store"));
        return res.body();
    }
    private static byte[] complete(InputStream input) throws Exception {
        try (input) {
            byte[] bytes = input.readAllBytes();
            check(bytes.length % 2 == 0 && bytes.length > 24600 && bytes.length < 2 * 24600 * 22);
            var pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int peak = 0;
            while (pcm.hasRemaining()) peak = Math.max(peak, Math.abs(pcm.getShort()));
            check(peak > 500 && peak < 32200);
            return bytes;
        }
    }
    private void run(DesktopServer server, String mode) throws Exception {
        boolean voice = !"silent".equals(mode);
        String[] url = server.begin().split("/#");
        origin = url[0];
        token = url[1];
        token = post("open",new JSONObject(),200).getString("session");
        check(post("start",new JSONObject(),200).getBoolean("voice") == voice);
        check(post("select", new JSONObject().put("title", "驿站"), 200).getBoolean("voice") == voice);
        var ticket = ask(1, SHORT, null);
        post("voice", ticket, 409);
        post("shown", ticket, 200);
        post("voice", ticket, 409);
        check(ProcessHandle.current().children().findAny().isEmpty());
        ticket = ask(2, SHORT);
        post("voice", ticket, 409);
        boolean broken = "broken".equals(mode);
        if (broken) {
            for (int i = 0; i < 100 && post("start", new JSONObject(), 200).getBoolean("voice"); i++)
                Thread.sleep(15);
        }
        check(post("shown", ticket, 200).getBoolean("voice") == (voice && !broken));
        post("shown", ticket, 409);
        String valid = token;
        token = "wrong-session";
        post("voice", ticket, 403);
        token = valid;
        post("voice", new JSONObject(ticket.toString()).put("text", "多余的字"), 400);
        var rejected = post("voice", new JSONObject(ticket.toString()).put("ticket", "wrong"), 409);
        if (voice && !broken) check(!rejected.has("voice"));
        post("voice", new JSONObject(ticket.toString()).put("id", 1), 409);
        if (!voice) {
            post("voice", ticket, 409);
            check(ProcessHandle.current().children().findAny().isEmpty());
            System.out.println("PASS disabled voice and authenticated one-shot protocol");
            return;
        }
        if (broken) {
            check(!post("voice", ticket, 409).getBoolean("voice"));
            check(!post("start", new JSONObject(), 200).getBoolean("voice"));
            var textOnly = ask(3, LONG);
            check(!post("shown", textOnly, 200).getBoolean("voice"));
            check(!post("voice", textOnly, 409).getBoolean("voice"));
            check(post("start", new JSONObject(), 200).getJSONArray("history").length() == 3);
            System.out.println("PASS speech worker launch failure preserves text and history");
            return;
        }
        byte[] original = complete(stream(ticket));
        post("voice", ticket, 409);
        var worker = ProcessHandle.current().children().findFirst().orElseThrow();
        for (int i = 3; i <= 5; i++) {
            ticket = ask(i, LONG);
            post("shown", ticket, 200);
            try (InputStream pcm = stream(ticket)) {
                check(pcm.readNBytes(1000).length == 1000);
                post("voice", ticket, 409);
                if (i == 3) { stop(i); stop(i); }
                if (i == 4) post("select", new JSONObject().put("title", "另一站"), 200);
                if (i == 5) {
                    JSONObject next = ask(6, SHORT);
                    post("shown", next, 200);
                    stop(5);
                    check(Arrays.equals(original, complete(stream(next))));
                }
                check(pcm.readAllBytes().length < 24600 * 8);
            }
            post("voice", ticket, 409);
        }
        check(worker.isAlive());
        check(post("start",new JSONObject(),200).getJSONArray("history").length() == 2);
        ticket = ask(7, LONG);
        stop(7);
        post("shown", ticket, 200);
        post("voice", ticket, 409);
        check(worker.isAlive());
        ticket = ask(8, SHORT);
        mute(8);
        retired(worker);
        check(post("shown", ticket, 200).getBoolean("voice"));
        post("voice", ticket, 409);
        mute(9); // A large request can arrive after its mute.
        ticket = ask(9, SHORT);
        post("shown", ticket, 200);
        post("voice", ticket, 409);
        check(ProcessHandle.current().children().findAny().isEmpty());
        // The worker must start before the provider releases any text.
        gate = new CountDownLatch(1);
        try (var tasks = Executors.newSingleThreadExecutor()) {
            var pending = tasks.submit(() -> ask(10, SHORT));
            try {
                for (int i = 0; i < 200 && ProcessHandle.current().children().findAny().isEmpty(); i++)
                    Thread.sleep(15);
                worker = ProcessHandle.current().children().findFirst().orElseThrow();
                check(!pending.isDone());
                mute(9);
            } finally { gate.countDown(); }
            ticket = pending.get(4, TimeUnit.SECONDS);
        }
        post("shown", ticket, 200);
        check(Arrays.equals(original, complete(stream(ticket))) && worker.isAlive());
        ticket = ask(11, SHORT, false);
        retired(worker);
        post("shown", ticket, 200);
        post("voice", ticket, 409);
        ticket = ask(12, LONG);
        post("shown", ticket, 200);
        try (InputStream pcm = stream(ticket)) {
            check(pcm.read() >= 0);
            worker = ProcessHandle.current().children().findFirst().orElseThrow();
            server.close();
            retired(worker);
        }
        System.out.println("PASS parallel warmup, real PCM, receipts, cancellation, mute, cleanup and shutdown");
    }

    public static void main(String[] args) throws Exception {
        offline();
        Path site = Path.of(args[0]);
        var provider = new Provider(Provider.OPENAI, "https://test.invalid", "synthetic", "fake-secret");
        try (var app = new DesktopHost(site.resolveSibling("test-" + args[1]), site, provider);
             var server = new DesktopServer(app, site, true)) {
            new DeskVoiceCheck().run(server, args[1]);
        }
    }
}
