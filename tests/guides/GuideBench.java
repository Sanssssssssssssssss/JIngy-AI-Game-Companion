package cn.xiaojing.duo;

import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Isolated desktop text conversations, with the shipped AIRI and web tools. */
final class GuideBench extends SessionHost {
    private static final String CHAT = "闲聊";
    private final Provider provider;
    private final File journal;

    GuideBench(Provider provider) throws IOException {
        this.provider = provider;
        journal = Files.createTempDirectory("scene-").toFile();
    }

    @Override public File files() { return journal; }
    @Override public Provider provider() { return provider; }
    @Override public long elapsedRealtime() { return System.nanoTime() / 1_000_000; }

    private static final class Trace implements ReplyTransport.Probe {
        final JSONArray progress = new JSONArray(), calls = new JSONArray(), timing = new JSONArray();
        final long started = System.nanoTime();
        private long elapsedMs() { return (System.nanoTime() - started) / 1_000_000; }
        final Set<String> urls = new LinkedHashSet<>();
        final JSONObject usage = new JSONObject();
        final JSONArray packets;
        int requests, history = -1;

        Trace(boolean capture) { packets = capture ? new JSONArray() : null; }
        public void prepared(byte[] packet, int frames, String model, String notes) {}
        public void memory(int count, int pairs, String context) { history = pairs; }
        public void written() {
            requests++;
            timing.put(new JSONObject().put("written_ms", elapsedMs()));
        }
        public void uploaded(byte[] request) {
            if (packets == null) return;
            JSONObject body = new JSONObject(new String(request, UTF_8));
            // Keep only visible chat fields. In particular, reasoning_content on
            // tool calls must never cross the worker's output pipe.
            for (Object message : body.getJSONArray("messages")) {
                JSONObject m = (JSONObject) message;
                m.keySet().retainAll(Set.of("role", "content", "tool_calls", "tool_call_id", "name"));
            }
            packets.put(body);
        }
        public void answered(String response) {
            timing.getJSONObject(requests - 1).put("answered_ms", elapsedMs());
            // Retain only the provider's filtered metering from model responses.
            JSONObject counts = new JSONObject(response).optJSONObject("usage");
            calls.put(counts == null ? JSONObject.NULL : counts);
            if (counts != null) for (String name : counts.keySet())
                usage.put(name, usage.optLong(name, 0) + counts.getLong(name));
        }
    }

    private static JSONObject ask(PocketAgent agent, String question, boolean capture) {
        Trace trace = new Trace(capture);
        // Disable automatic repair so the first 429 ends the batch, even for short waits.
        ReplyTransport net = new ReplyTransport(false, false, true);
        net.probe = trace;
        net.events = (type, line, mood) -> {
            if (type.equals("agentSource")) trace.urls.add(line);
            if (type.equals("agentProgress") && !line.isBlank())
                trace.progress.put(new JSONObject().put("ms", net.elapsed()).put("line", line));
        };
        String status = "silent", answer = "";
        int ms;
        try {
            var turn = agent.reply(CHAT, question, null, null, null, null, false, net, () -> true);
            ms = net.elapsed();
            int split = turn.spoken.indexOf('|');
            if (split > 0 && split < turn.spoken.length() - 1) {
                answer = turn.spoken.substring(split + 1);
                status = "ok";
                agent.observe(CHAT, turn);
                agent.remember(CHAT, question, turn.spoken, turn.seen, turn.performance);
            } else agent.cancel();
        } catch (Exception failure) {
            ms = net.elapsed();
            status = net.status >= 400 ? "http_" + net.status :
                    failure instanceof SocketTimeoutException ? "timeout" : failure.getClass().getSimpleName();
            agent.cancel();
        }
        return new JSONObject().put("status", status).put("answer", answer).put("ms", ms)
                .put("tools", new JSONArray(net.tools())).put("urls", new JSONArray(trace.urls))
                .put("progress", trace.progress).put("history_pairs", trace.history)
                .put("model", ReplyTransport.MODEL).put("model_calls", net.modelCalls)
                .put("requests", trace.requests).put("http", net.status).put("retry_seconds", net.retrySeconds)
                .put("timing", trace.timing).put("usage", trace.usage)
                .put("usage_by_call", trace.calls).put("packets", trace.packets);
    }

    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, UTF_8));
        var output = new PrintWriter(new OutputStreamWriter(System.out, UTF_8), true);
        Provider provider = Provider.command(input.readLine());
        try (var bridge = new SessionBridge(Path.of(args[0]), args[1])) {
            PocketAgent agent = null;
            for (String line; (line = input.readLine()) != null;) {
                JSONObject item = new JSONObject(line);
                if (item.getBoolean("first")) {
                    if (agent != null) agent.reset();
                    agent = new PocketAgent(new GuideBench(provider), bridge.airi);
                }
                JSONObject row = ask(agent, item.getString("question"), item.optBoolean("capture"));
                output.println(row);
                if (row.getInt("http") == 429) break;
            }
            Backlog.barrier();
        }
    }
}
