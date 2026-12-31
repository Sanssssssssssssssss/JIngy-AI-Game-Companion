package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.cert.Certificate;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;

/** Exercises the shared agent with synthetic AIRI turns and in-memory HTTP bodies. */
public final class DeskDialogCheck {
    private static final String GAME = "海边驿站", LINE = "风停了，咱们回家吧。";
    private static final byte[] JPEG = {(byte) 255, (byte) 216, 5, (byte) 255, (byte) 217};

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    interface Attempt { void run() throws Exception; }
    private static void fails(Class<? extends Exception> type, Attempt action) throws Exception {
        try { action.run(); }
        catch (Exception e) { if (type.isInstance(e)) return; throw e; }
        throw new AssertionError("Unexpected success");
    }

    private static final class Exchange {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final ByteArrayOutputStream packet = new ByteArrayOutputStream();
        String retryAfter;
        final String line;
        Exchange() { this(LINE); release.countDown(); }
        Exchange(String delayed) { line = delayed; queue.add(this); }
        InputStream reply() throws IOException {
            entered.countDown();
            try { check(release.await(6, SECONDS)); }
            catch (InterruptedException e) { throw new InterruptedIOException(); }
            var turn = new JSONObject().put("line", line).put("mood", "开心").put("cue", 6)
                    .put("intensity", 3).put("seen", "渡口今日停航")
                    .put("beats", new JSONArray().put(new JSONObject().put("word", "咱们").put("mood", "关心")));
            var message = new JSONObject().put("content", turn.toString());
            if (line == null) {
                var fn = new JSONObject().put("name","progress")
                        .put("arguments",new JSONObject().put("line","让我看看。").toString());
                var call = new JSONObject().put("id","note1").put("type","function").put("function",fn);
                message = new JSONObject().put("tool_calls",new JSONArray().put(call));
            }
            var choice = new JSONObject().put("finish_reason", line == null ? "tool_calls" : "stop")
                    .put("message", message);
            var envelope = new JSONObject().put("model", "synthetic").put("choices", new JSONArray().put(choice));
            return new ByteArrayInputStream(envelope.toString().getBytes(UTF_8));
        }
    }
    private static final ConcurrentLinkedQueue<Exchange> queue = new ConcurrentLinkedQueue<>();
    private static void offline() {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            protected URLConnection openConnection(URL u) { throw new AssertionError(); }
            protected URLConnection openConnection(URL u, Proxy proxy) {
                check(proxy == Proxy.NO_PROXY && u.getHost().equals("test.invalid"));
                Exchange exchange = queue.remove();
                return new HttpsURLConnection(u) {
                    public void connect() {}
                    public void disconnect() {} // The old reply can still arrive after interruption.
                    public boolean usingProxy() { return false; }
                    public String getCipherSuite() { return ""; }
                    public Certificate[] getLocalCertificates() { return null; }
                    public Certificate[] getServerCertificates() { return null; }
                    public OutputStream getOutputStream() { return exchange.packet; }
                    public int getResponseCode() { return exchange.retryAfter == null ? 200 : 429; }
                    public String getHeaderField(String key) {
                        return "Retry-After".equals(key) ? exchange.retryAfter : null;
                    }
                    public InputStream getInputStream() throws IOException { return exchange.reply(); }
                };
            }
        });
    }

    // The standalone JVM checks only the host. window.py exercises the actual AIRI bundle.
    static JSONObject step(String method, JSONArray args) {
        return switch (method) {
            case "begin" -> {
                var messages = new JSONArray().put(new JSONObject().put("role","user").put("content",args.getString(2)));
                yield new JSONObject().put("op","model").put("packet",
                        new JSONObject().put("messages",messages).put("max_tokens",2048));
            }
            case "resume" -> new JSONObject(args.getJSONObject(2).getJSONArray("choices")
                    .getJSONObject(0).getJSONObject("message").getString("content")).put("op","final");
            default -> null;
        };
    }
    private final AiriSession airi = new AiriSession(this::dispatch);
    private final List<String> committed = new CopyOnWriteArrayList<>();
    private void dispatch(String method, JSONArray args) {
        if (method.equals("finish") && !args.isNull(1)) committed.add(args.getString(1));
        var step = step(method, args);
        if (step != null) airi.accept(args.getInt(0), method.equals("begin") ? 1 : 2, step.toString());
    }

    private void exercise(Path folder) throws Exception {
        Path home = folder.resolve("home");
        Files.writeString(folder.resolve("persona.txt"), "合成测试");
        var provider = new Provider(Provider.OPENAI, "https://test.invalid", "synthetic", "fake-secret");
        try (var host = new DesktopHost(home, folder, provider);
             var dialogue = new DesktopDialogue(host, airi, true, (id,line) -> {});
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var initial = dialogue.start();
            check(initial.getBoolean("configured") && initial.getString("title").equals("闲聊"));
            check(initial.getString("skin").equals("base") && initial.getString("room").equals("den"));
            dialogue.look("fox", "bay");
            fails(IllegalArgumentException.class, () -> dialogue.look("base", "../bad"));
            fails(IllegalArgumentException.class, () -> dialogue.select("啊".repeat(57)));
            fails(IllegalArgumentException.class, () -> dialogue.select("驿站\ud83c"));
            fails(IllegalArgumentException.class, () -> dialogue.ask(1, "啊".repeat(241), null));
            dialogue.select(GAME);
            airi.loaded = true;
            var frame = new Exchange();
            var offered = dialogue.ask(1, "渡口怎么了？", JPEG);
            check(frame.packet.toString(UTF_8).contains("image_url"));
            check(dialogue.start().getJSONArray("history").isEmpty() && committed.isEmpty());
            dialogue.cancel(1);
            check(!dialogue.shown(1, offered.getString("ticket")));
            fails(InterruptedIOException.class, () -> dialogue.ask(1, "重放", null));
            dialogue.cancel(2);
            fails(InterruptedIOException.class, () -> dialogue.ask(2, "晚到", null));

            var stale = new Exchange("这条已经过时。");
            var old = workers.submit(() -> {
                fails(InterruptedIOException.class, () -> dialogue.ask(3, "旧问题", null));
                return null;
            });
            check(stale.entered.await(3, SECONDS));
            dialogue.select("闲聊");
            dialogue.select(GAME);
            var current = new Exchange();
            var answer = dialogue.ask(4, "回家吗？", null);
            stale.release.countDown();
            old.get(3, SECONDS);
            String packet = current.packet.toString(UTF_8);
            check(!packet.contains("旧问题") && !packet.contains("停航") && !packet.contains("渡口怎么了"));
            check(answer.getString("line").equals(LINE));
            check(answer.getInt("cue") == 6 && answer.getInt("intensity") == 3 && answer.getString("mood").equals("开心"));
            check(answer.getJSONArray("beats").getJSONObject(0).getInt("at") == 4);
            String ticket = answer.getString("ticket");
            dialogue.cancel(3);
            check(!dialogue.shown(3, ticket) && !dialogue.shown(4, offered.getString("ticket")));
            check(committed.isEmpty() && dialogue.shown(4, ticket) && !dialogue.shown(4, ticket));
            check(committed.equals(List.of(LINE)));
            check(dialogue.start().getJSONArray("history").length() == 1);

            new Exchange();
            var next = dialogue.ask(5, "还有谁呢？", null);
            check(dialogue.select("闲聊").getJSONArray("history").isEmpty());
            check(!dialogue.shown(5, next.getString("ticket")));
            new Exchange();
            String closing = dialogue.ask(6, "走吧", null).getString("ticket");
            dialogue.close();
            check(!dialogue.shown(6, closing));
        }
        try (var host = new DesktopHost(home, folder, null);
             var dialogue = new DesktopDialogue(host, airi, false, (id,line) -> {})) {
            var state = dialogue.start();
            check(!state.getBoolean("configured") && state.getString("skin").equals("fox"));
            check(state.getString("room").equals("bay") && state.getJSONArray("history").isEmpty());
            check(state.getJSONArray("titles").toList().contains(GAME));
            var history = dialogue.select(GAME).getJSONArray("history");
            check(history.length() == 1 && history.getJSONObject(0).getString("question").equals("回家吗？"));
            check(history.getJSONObject(0).length() == 2 && history.getJSONObject(0).getString("answer").equals(LINE));
            fails(IOException.class, () -> dialogue.ask(1, "你好", null));
        }
        check(queue.isEmpty());
    }

    private static void browser(Path site) throws Exception {
        var provider = new Provider(Provider.OPENAI, "https://test.invalid", "synthetic", "fake-secret");
        var first = new Exchange(null);
        first.release.countDown();
        var tool = new Exchange();
        var follow = new Exchange();
        var frame = new Exchange();
        var limited = new Exchange();
        limited.retryAfter = "3600";
        try (var host = new DesktopHost(site.resolveSibling("browser-check"), site, provider);
             var server = new DesktopServer(host, site, true)) {
            System.out.println(server.begin());
            server.await();
        }
        check(queue.isEmpty());
        check(new JSONObject(first.packet.toString(UTF_8)).getJSONArray("tools").length() > 0);
        var messages = new JSONObject(tool.packet.toString(UTF_8)).getJSONArray("messages");
        var receipt = messages.getJSONObject(messages.length() - 1);
        check(receipt.getString("role").equals("tool") && receipt.getString("tool_call_id").equals("note1")
                && !receipt.getString("content").isBlank());
        check(follow.packet.toString(UTF_8).contains("让我看看。 " + LINE) && follow.packet.toString(UTF_8).contains("汤圆"));
        check(frame.packet.toString(UTF_8).contains("image_url"));
    }

    public static void main(String[] args) throws Exception {
        offline();
        if (args.length == 1) { browser(Path.of(args[0])); return; }
        Path folder = Files.createTempDirectory("desktop-dialogue-");
        try { new DeskDialogCheck().exercise(folder); }
        finally {
            try (var paths = Files.walk(folder)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println("PASS desktop dialogue, AIRI, frame, cancellation, rapid switching and receipts");
    }
}
