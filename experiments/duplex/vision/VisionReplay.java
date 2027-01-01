package cn.xiaojing.duo;

import java.util.Arrays;

/** Synthetic 80x48 luma replay. No device, JPEG, timer sleeps, network or model. */
public final class VisionReplay {
    static final int END = 180000;
    // Android video poll and minimum GameReader interval in ms.
    static final int POLL = 850, GAP = 360;
    enum Change { STILL, CURSOR, HUD, TICKER, LINE, DIGIT, CUT }
    record Tape(String name, boolean video, Change kind, int period, int visible) {
        int[] pixels(int t, int id) {
            int[] key = new int[80 * 48];
            for (int y = 0; y < 48; y++) for (int x = 0; x < 80; x++) {
                int k = y * 80 + x;
                key[k] = 180 + 70 * ((x / 10 + y / 8) % 4);
                if (kind == Change.CUT && y < 30 && id > 0)
                    key[k] = 510 + 120 * ((x / 14 + y / 7 + id) % 3);
                if (kind == Change.LINE && y >= 36 && y < 41 && x >= 12 && x < 68
                        && id > 0 && (x + 3 * y + id) % 5 < 2) key[k] = 925;
                if (kind == Change.DIGIT && id > 0 && x >= 42 && x < 44 && y >= 35 && y < 37)
                    key[k] = 980;
                // Idle animation. No dialogue or camera event.
                if (kind == Change.TICKER && t / 2700 % 2 == 0
                        && y >= 39 && y < 42 && x >= 24 && x < 47) key[k] = 880;
                if ((kind == Change.HUD || kind == Change.CURSOR) && t / 1300 % 2 == 0
                        && y >= 38 && y < 40 && x >= 50 && x < (kind == Change.HUD ? 58 : 52)) key[k] = 880;
            }
            return key;
        }
    }

    static final class Stats {
        int captures, probes, promoted, slots, proposed, total, seen, noticed, noise, maxLag;
        public String toString() {
            return String.format("%4d %4d %4d %4d %3d %3d %3d/%3d %3d %3d %4d",
                    captures + probes - promoted, probes, promoted,
                    captures, slots, proposed, seen, total, noticed, noise, maxLag);
        }
    }
    static void require(boolean ok, String name) { if (!ok) throw new AssertionError(name); }

    enum Mode { BASE, SLOW, BAND }
    static Stats replay(Tape tape, Mode mode) {
        Stats s = new Stats();
        for (int phase = 0; phase < 3; phase++) {
            int first = 25130 + 971 * phase;
            int period = tape.period + 137 * phase;
            int visible = tape.visible == tape.period ? period : tape.visible;
            for (int t = first; t + visible <= END; t += period) if (visible > 0) s.total++;
            WatchClock clock = new WatchClock();
            WatchFrames frames = new WatchFrames();
            PageCadence game = new PageCadence();
            StillGate gate = new StillGate();
            boolean film = tape.video;
            int[] kept = null;
            int prior = 0, seen = 0, noticed = 0;
            long gameAt = 0;
            boolean probe = mode == Mode.BAND;
            for (long now = 0; now < END; now = film || (probe && gameAt - now >= POLL + GAP) ? now + POLL : gameAt) {
                if (film) clock.update("episode", now, now, true, 1f);
                String slot = film ? clock.due(now, -1, -1, true) : "";
                boolean ready = film ? frames.ready(now, 1) : now >= gameAt;
                boolean auto = !slot.isEmpty();
                boolean tiny = !auto && (!ready || gate.earliest(now) > now);
                if (tiny && !probe) continue;
                int t = (int)now - first;
                int id = t >= 0 && t % period < visible && first + t / period * period + visible <= END
                        ? 1 + t / period : 0;
                int[] key = tape.pixels((int)now, id);
                if (tiny) {
                    s.probes++;
                    if (!gate.subtitle(key)) continue;
                    s.promoted++; // One window read, now processed as a full frame.
                }
                s.captures++;
                if (auto) {
                    // A real visual turn takes its own fresh shot and does not refresh passive history.
                    s.slots++;
                    clock.take(now, slot);
                    if (frames.offer(key)) s.proposed++;
                    continue;
                }
                if (mode != Mode.BASE) gate.observe(key, now, film);
                if (film) {
                    frames.started(now);
                    frames.retain(new byte[]{(byte)id}, key, 1, now);
                } else {
                    boolean stable = game.inspect(key, now, true);
                    gameAt = gate.earliest(now + game.delay());
                    if (!stable) continue;
                }
                if (id > seen) {
                    s.seen++;
                    seen = id;
                    s.maxLag = Math.max(s.maxLag, (int)now - first - (id - 1) * period);
                }
                // Same diagnostic for all policies. This is a visible difference, not a model call.
                if (kept == null || !PageHistory.sameLine(key, kept)) {
                    if (kept != null && prior == id) s.noise++;
                    if (id > noticed) { s.noticed++; noticed = id; }
                    kept = key;
                }
                prior = id;
            }
        }
        return s;
    }

    // A worker must still own the visible window and scene when its result arrives.
    record Shot(StillGate owner, int generation, long at) {
        boolean valid(StillGate active, WatchClock clock, long now, boolean manual) {
            return owner != null && owner == active && now >= at && now - at < 1800
                    && (manual ? clock.sameScene(generation) : clock.fresh(generation, at, now));
        }
    }
    static void transitions(int offset) {
        WatchClock clock = new WatchClock();
        StillGate gate = new StillGate();
        int[] key = new Tape("menu", true, Change.STILL, END, 0).pixels(0, 0);
        long now = offset, pos = 60000;
        for (int i = 0; i <= 16; i++, now += 850, pos += 850) {
            clock.update("one", now, pos, true, 1f);
            if (i % 4 == 0) gate.observe(key, now, true);
        }
        require(gate.earliest(now) > now, "no backoff");
        WatchFrames history = new WatchFrames();
        history.ready(now, 1);
        byte[] previous = {7};
        WatchMoment first = new WatchMoment(true, "车站", "one", pos - 1, true, 1, "", "");
        WatchMoment paused = new WatchMoment(true, "车站", "one", pos, false, 1, "", "");
        history.retain(previous, key, 1, now, first);
        int[] current = new Tape("next", true, Change.LINE, END, 0).pixels(0, 1);
        Shot pending = new Shot(gate, clock.generation, now);
        clock.update("one", now, pos, false, 1f);
        require(!pending.valid(gate, clock, now, false) && clock.due(now, pos, -1, true).isEmpty(), "pause");
        // Manual questions take a new frame even while paused and reset idle backoff.
        clock.player(now);
        gate.wake();
        Shot asked = new Shot(gate, clock.generation, now);
        require(gate.earliest(now) == now && asked.valid(gate, clock, now, true), "manual");
        require(history.comparison(history.snapshot(), current, 1, now, paused) == null, "same-tick frame");
        require(history.comparison(history.snapshot(), current, 1, now + 1, paused).image == previous, "paused history");
        require(history.comparison(history.snapshot(), current, 2, now + 1, paused) == null, "wrong window");
        clock.update("one", now += 850 + offset, pos, true, 1f);
        require(asked.valid(gate, clock, now, true) && !asked.valid(gate, clock, asked.at + 1800, true), "manual age");
        Shot late = new Shot(gate, clock.generation, now);
        clock.update("one", now += 850, pos -= 1000 + 16L * offset, true, 1f);
        require(!late.valid(gate, clock, now, true) && !late.valid(gate, clock, now, false), "rewind");
        history.ready(now, -1);
        require(history.comparison(history.snapshot(), current, 1, now, paused) == null, "cleared history");
        gate = new StillGate();
        Shot old = new Shot(gate, clock.generation, now);
        clock.update("two", now += 850, 0, true, 1f);
        require(!old.valid(gate, clock, now, true), "episode");
        Shot frame = new Shot(gate, clock.generation, now);
        require(!frame.valid(null, clock, now, true) && !frame.valid(new StillGate(), clock, now, true), "revoke/game");
        PageHistory game = PageHistory.EMPTY.retain(previous, key, 1, now);
        require(game.previous(current, 1, now) != null && game.previous(current, 2, now) == null, "different game");
        require(!WatchFrames.usable(new int[3840]), "blank");
    }

    public static void main(String[] args) {
        for (int offset : new int[]{0, 283, 741}) transitions(offset);
        System.out.println("3 x pause, manual, resume, age, rewind, episode, revoke, game: OK");
        System.out.println("name       mode reads probe up full slot ask seen/total noticed noise maxLagMs");
        for (Tape t : Arrays.asList(
            new Tape("G-menu", false, Change.STILL, END, 0),
            new Tape("G-cursor", false, Change.CURSOR, END, 0),
            new Tape("V-menu", true, Change.STILL, END, 0),
            new Tape("V-hud", true, Change.HUD, END, 0),
            new Tape("V-ticker", true, Change.TICKER, END, 0),
            new Tape("G-page", false, Change.LINE, 5000, 5000),
            new Tape("G-brief", false, Change.LINE, 17000, 1250),
            new Tape("G-digit", false, Change.DIGIT, 8000, 3500),
            new Tape("V-caption", true, Change.LINE, 4800, 4800),
            new Tape("V-flash", true, Change.LINE, 17000, 1250),
            new Tape("G-cut", false, Change.CUT, 7000, 7000),
            new Tape("V-cut", true, Change.CUT, 8000, 8000),
            new Tape("V-short", true, Change.CUT, 17500, 3000))) {
            Stats base = replay(t, Mode.BASE);
            for (Mode mode : Mode.values()) {
                Stats s = mode == Mode.BASE ? base : replay(t, mode);
                require(base.slots == s.slots && base.proposed == s.proposed, "visual budget " + t.name);
                System.out.printf("%-10s %-4s %s%n", t.name, mode, s);
            }
        }
    }
}
