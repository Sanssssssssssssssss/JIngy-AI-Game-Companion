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
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Synthetic provider, actual authenticated loopback and optional Hojo worker. Never plays or saves PCM. */
public final class DeskVoiceCheck {
    private static final String SHORT = "等一下，这局我也想玩。";
    private static final String LONG = "我刚才还以为那边只有一堵墙，结果你把灯点亮以后，才看清后头还有条小路，刚好能绕回桥那边。";
    private static volatile String reply = SHORT;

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
                    public int getResponseCode() { return 200; }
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
        reply = line;
        var result = post("ask", new JSONObject().put("id", id).put("question", "一起走吗" + id + "？").put("jpeg",""), 200);
        check(result.getString("line").equals(line));
        return new JSONObject().put("id", id).put("ticket", result.getString("ticket"));
    }
    private void stop(int id) throws Exception {
        check(post("stopVoice", new JSONObject().put("id", id), 200).isEmpty());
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
        var ticket = ask(1, SHORT);
        post("voice", ticket, 409);
        stop(1);
        post("shown", ticket, 200);
        post("voice", ticket, 409);
        stop(1);
        ticket = ask(2, SHORT);
        check(post("shown", ticket, 200).getBoolean("voice") == voice);
        post("shown", ticket, 409);
        String valid = token;
        token = "wrong-session";
        post("voice", ticket, 403);
        token = valid;
        post("voice", new JSONObject(ticket.toString()).put("text", "多余的字"), 400);
        var rejected = post("voice", new JSONObject(ticket.toString()).put("ticket", "wrong"), 409);
        if (voice) check(!rejected.has("voice"));
        post("voice", new JSONObject(ticket.toString()).put("id", 1), 409);
        if (!voice) {
            post("voice", ticket, 409);
            check(ProcessHandle.current().children().findAny().isEmpty());
            System.out.println("PASS disabled voice and authenticated one-shot protocol");
            return;
        }
        check(ProcessHandle.current().children().findAny().isEmpty());
        if ("broken".equals(mode)) {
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
        post("shown", ticket, 200);
        stop(7);
        post("voice", ticket, 409);
        ticket = ask(8, LONG);
        post("shown", ticket, 200);
        try (InputStream pcm = stream(ticket)) {
            check(pcm.read() >= 0);
            server.close();
            worker.onExit().get(4, TimeUnit.SECONDS);
        }
        System.out.println("PASS real streamed PCM, one-shot receipts, cancellation, replacement and shutdown");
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
