package cn.xiaojing.duo;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.json.JSONArray;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One browser lifetime. Only an acknowledged line enters the shared journal. */
final class DesktopDialogue implements AutoCloseable {
    private static final String CHAT = "闲聊";
    private static final Set<String> SKINS = Set.of("base", "sakura", "echo", "fox");
    private static final Set<String> ROOMS = Set.of("den", "consoles", "figures", "retro", "bay", "room");

    private final PocketAgent mind;
    private final BiConsumer<Integer,String> progress;
    private final AgentStore settings;
    private DesktopVoice voice = new DesktopVoice();
    private final boolean configured;
    private String title;
    private boolean closed;
    private int latest, mutedThrough;
    // The agent checks ownership while holding its own lock. Never take this
    // object's monitor in that callback or cancellation can deadlock.
    private volatile Request active;

    private static final class Request {
        final int id;
        final String title, question;
        PocketAgent.Turn answer;
        String ticket;
        boolean stopped;

        Request(int id, String title, String question) {
            this.id = id;
            this.title = title;
            this.question = question;
        }
    }

    DesktopDialogue(DesktopHost host, AiriSession airi, boolean configured, BiConsumer<Integer,String> progress) {
        mind = new PocketAgent(host, airi);
        this.progress = progress;
        settings = host.store("desktop");
        this.configured = configured;
        String last = settings.getString("title", CHAT);
        title = validTitle(last) ? last : CHAT;
    }

    private boolean validTitle(String value) {
        // The journal keys are derived from UTF-8. A split surrogate would
        // otherwise open the same game as a literal question mark.
        return !value.isBlank() && value.length() <= 56 && UTF_8.newEncoder().canEncode(value) && mind.allowGame(value);
    }

    private void requireOpen() throws IOException {
        if (closed) throw new InterruptedIOException();
    }

    synchronized JSONObject start() throws IOException {
        requireOpen();
        var names = new LinkedHashSet<String>();
        names.add(title);
        names.add(CHAT);
        var known = new JSONArray(mind.library());
        for (int i = 0; i < known.length(); i++) {
            String name = known.getString(i);
            if (validTitle(name)) names.add(name);
        }
        var page = new JSONObject(mind.dialoguePage(title, null, 0, 50, null, () -> false));
        if (page.optBoolean("error")) throw new IOException("对话记录读取失败。");
        var history = new JSONArray();
        var rows = page.getJSONArray("rows");
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.getJSONObject(i);
            String question = row.getString("question"), answer = row.getString("answer");
            if (!question.isBlank() && !answer.isBlank())
                history.put(new JSONObject().put("question", question).put("answer", answer));
        }
        String skin = settings.getString("skin", "base"), room = settings.getString("room", "den");
        return new JSONObject().put("configured", configured).put("title", title).put("voice", voice.enabled())
                .put("titles", new JSONArray(names)).put("history", history)
                .put("skin", SKINS.contains(skin) ? skin : "base")
                .put("room", ROOMS.contains(room) ? room : "den");
    }

    synchronized JSONObject select(String value) throws IOException {
        requireOpen();
        String name = value == null ? "" : value.strip();
        if (!validTitle(name)) throw new IllegalArgumentException();
        voice.reset();
        active = null;
        if (mind.currentRun(name).isEmpty()) {
            if (!mind.session(name, "new", "")) throw new IOException("游戏记录创建失败。");
        } else mind.reset();
        settings.edit().putString("title", name).apply();
        title = name;
        return start();
    }

    synchronized void look(String skin, String room) throws IOException {
        requireOpen();
        if (skin == null || room == null || !SKINS.contains(skin) || !ROOMS.contains(room))
            throw new IllegalArgumentException();
        settings.edit().putString("skin", skin).putString("room", room).apply();
    }

    JSONObject ask(int id, String question, byte[] jpeg) throws Exception {
        return ask(id, question, jpeg, false);
    }

    JSONObject ask(int id, String question, byte[] jpeg, boolean readAloud) throws Exception {
        String text = question == null ? "" : question.strip();
        if (id <= 0 || text.isEmpty() || text.length() > 240 || !UTF_8.newEncoder().canEncode(text))
            throw new IllegalArgumentException();
        Request request;
        synchronized (this) {
            requireOpen();
            if (!configured) throw new IOException("尚未设置连接。");
            if (id <= latest) throw new InterruptedIOException();
            latest = id;
            voice.reset();
            discard();
            active = request = new Request(id, title, text);
            if (!readAloud) mute(id);
            if (id > mutedThrough) voice.warm();
        }
        try {
            var transport = new ReplyTransport(false, false);
            transport.events = (type, line, mood) -> {
                if (active == request && type.equals("agentProgress") && !line.isBlank())
                    progress.accept(id, line);
            };
            var turn = mind.reply(request.title, text, jpeg, null, null, null, false, transport,
                    () -> active == request);
            synchronized (this) {
                if (active != request) throw new InterruptedIOException();
                if ("安静".equals(turn.spoken)) {
                    discard();
                    return new JSONObject().put("id", id).put("silent", true)
                            .put("routine", turn.performance.routine).put("intensity", turn.performance.intensity);
                }
                int split = turn.spoken.indexOf('|');
                if (split < 1 || split == turn.spoken.length() - 1) throw new IOException("这一句没接上。");
                request.answer = turn;
                request.ticket = UUID.randomUUID().toString();
                var performance = turn.performance;
                return new JSONObject().put("id", id).put("ticket", request.ticket)
                        .put("mood", turn.spoken.substring(0, split)).put("line", turn.spoken.substring(split + 1))
                        .put("transcript", turn.transcript.equals(turn.spoken) ? null : turn.transcript.substring(split + 1))
                        .put("cue", performance.cue).put("intensity", performance.intensity)
                        .put("beats", performance.beats).put("routine", performance.routine);
            }
        } catch (Exception failure) {
            synchronized (this) {
                if (active != request) throw new InterruptedIOException();
                discard();
            }
            throw failure;
        }
    }

    private void discard() {
        if (active == null) return;
        active = null;
        mind.cancel();
    }

    synchronized void cancel(int id) {
        // HTTP workers may see the cancellation before the corresponding ask.
        latest = Math.max(latest, id);
        voice.stop(id);
        if (active != null && active.id == id) discard();
    }

    synchronized boolean shown(int id, String ticket) {
        Request request = active;
        if (request == null || request.id != id || request.answer == null || !request.ticket.equals(ticket))
            return false;
        active = null;
        var turn = request.answer;
        mind.observe(request.title, turn);
        mind.remember(request.title, request.question, turn.transcript, turn.seen, turn.performance);
        if (!request.stopped && id > mutedThrough) voice.confirm(id, ticket, turn);
        return true;
    }

    synchronized boolean voiceAvailable() { return voice.enabled(); }

    synchronized DesktopVoice.Clip voice(int id, String ticket) throws IOException {
        requireOpen();
        return voice.claim(id, ticket);
    }

    // Mute may arrive before a large ask, or after a newer voiced question.
    // Replace the whole worker so late callbacks cannot disable its successor.
    private void mute(int id) {
        if (closed || id < latest || id <= mutedThrough) return;
        mutedThrough = id;
        if (voice.enabled()) {
            voice.close();
            voice = new DesktopVoice();
        }
    }

    synchronized void stopVoice(int id, boolean release) {
        // Stop may race the receipt, or arrive before the HTTP stream opens.
        if (active != null && active.id == id) active.stopped = true;
        if (release) mute(id);
        else voice.stop(id);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        active = null;
        voice.close();
        mind.reset();
    }
}
