package cn.xiaojing.duo;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Local synthetic profile, including the real session, note and backlog writers. */
public final class HostCheck {
    private static final String SECRET = "PRIVATE-synthetic-provider-123";
    private static final String GAME = "海边驿站";

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    interface Attempt { void run() throws Exception; }
    private static void fails(Class<? extends Exception> type, Attempt action) throws Exception {
        try { action.run(); }
        catch (Exception ex) {
            check(type.isInstance(ex) && ex.getCause() == null && !ex.toString().contains("PRIVATE"));
            return;
        }
        throw new AssertionError("Unexpected success");
    }
    private static void busy(Path home, Path assets) throws Exception {
        try (DesktopHost unexpected = new DesktopHost(home, assets, null)) {
            throw new AssertionError("Overlapping profile");
        } catch (IOException ex) {
            check(ex.getMessage().contains("窗口"));
        }
    }
    private static void childCheck(Path folder) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process child = new ProcessBuilder(java.toString(), "-XX:-UsePerfData",
                "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
                "-cp", System.getProperty("java.class.path"), HostCheck.class.getName(),
                "--check-lock", folder.toString()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try { check(child.waitFor(15, TimeUnit.SECONDS) && child.exitValue() == 0); }
        finally { if (child.isAlive()) child.destroyForcibly(); }
    }
    private static Path find(Path dir, String marker) throws Exception {
        try (var files = Files.list(dir)) {
            for (Path f : files.toList())
                if (Files.readString(f).contains(marker)) return f;
        }
        throw new AssertionError("Missing committed data");
    }

    private static void exercise(Path folder) throws Exception {
        Path home = folder.resolve("profile"), assets = Files.createDirectory(folder.resolve("assets"));
        Files.writeString(assets.resolve("persona.txt"), "你好");
        Files.writeString(assets.resolve("pinyin.js"), "test");
        Files.writeString(folder.resolve("PRIVATE.txt"), "PRIVATE");
        Provider supplied = Provider.command(SECRET);
        Path profile = home.resolve("private"), stores = profile.resolve("stores");
        String session;
        AgentStore.Editor stale;
        try (DesktopHost host = new DesktopHost(home, assets, supplied)) {
            check(host.provider() == supplied);
            long before = host.elapsedRealtime();
            try (var a = host.asset("persona.txt"); var b = host.asset("pinyin.js")) {
                check("你好".equals(new String(a.readAllBytes(), UTF_8)));
                check("test".equals(new String(b.readAllBytes(), UTF_8)));
            }
            check(host.elapsedRealtime() >= before);
            fails(IOException.class, () -> host.asset("../PRIVATE.txt"));
            fails(IllegalArgumentException.class, () -> host.store("../PRIVATE"));
            fails(IllegalArgumentException.class, () -> host.store("c:\\PRIVATE"));
            busy(home.resolve("."), assets);
            childCheck(folder);

            AgentStore store = host.store("settings");
            store.edit().putString("label", "PRIVATE-old").putLong("last", Long.MAX_VALUE).apply();
            Path data = find(stores, "PRIVATE-old");
            Path copy = data.resolveSibling("backup");
            Files.move(data, copy);
            Files.createDirectory(data);
            fails(IllegalStateException.class, () -> store.edit().putString("label", "PRIVATE-new")
                    .remove("last").apply());
            check(store.getString("label", "").equals("PRIVATE-old") && store.getLong("last", 0)==Long.MAX_VALUE);
            Files.delete(data);
            Files.move(copy, data);
            store.edit().remove("label").putString("line", "引号\"和\n换行").apply();
            host.store("Settings").edit().putString("line", "另一份").apply();
            try (var worker = Executors.newFixedThreadPool(3)) {
                List<Future<?>> writes = new java.util.ArrayList<>();
                for (int n=0; n<12; n++) {
                    var edit = store.edit().putLong("k/"+n, n);
                    writes.add(worker.submit(edit::apply));
                }
                for (Future<?> write : writes) write.get();
            }
            stale = store.edit().putString("after", "PRIVATE");
            WhaleBook book = new WhaleBook(host.store("whale.notes"));
            var page = book.open(GAME);
            check(book.save(page, "回旅店拿地图") == WhaleBook.Saved.OK);
            check(book.save(page, "旧窗口") == WhaleBook.Saved.STALE);
            PlaySessions sessions = new PlaySessions(host);
            session = sessions.current(GAME);
            check(!session.isEmpty());
            for (int i=0; i<70; i++) sessions.append(GAME, session, "还记得吗", "开心", "一起看海", "");
        }
        fails(IllegalStateException.class, stale::apply);
        long lines = 0;
        try (var paths = Files.walk(profile)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                String value = Files.readString(file);
                check(!value.contains(SECRET) && !file.toString().endsWith(".tmp"));
                if (file.toString().endsWith(".jsonl")) lines += value.lines().count();
                var acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
                if (acl != null) {
                    var user = file.getFileSystem().getUserPrincipalLookupService()
                            .lookupPrincipalByName(System.getProperty("user.name"));
                    check(acl.getAcl().stream().noneMatch(a -> a.type() == AclEntryType.ALLOW && !a.principal().equals(user)));
                }
            }
        }
        check(lines == 70);
        if (Files.getFileStore(profile).supportsFileAttributeView("posix"))
            check(Files.getPosixFilePermissions(profile).equals(PosixFilePermissions.fromString("rwx------")));
        try (DesktopHost host = new DesktopHost(home, assets, null)) {
            fails(IOException.class, host::provider);
            AgentStore store = host.store("settings");
            check(store.getLong("last", 0)==Long.MAX_VALUE && store.getString("label", null)==null);
            check("引号\"和\n换行".equals(store.getString("line", "")));
            check("另一份".equals(host.store("Settings").getString("line", "")));
            for (int i=0; i<12; i++) check(store.getLong("k/"+i, -1) == i);
            check(new WhaleBook(host.store("whale.notes")).read(GAME).equals("回旅店拿地图"));
            var sessions = new PlaySessions(host);
            check(session.equals(sessions.selected(GAME)) && sessions.backlog.recent(GAME, session, 70).size()==70);
        }
        Path data = find(stores, "另一份");
        Files.writeString(data, "{PRIVATE broken");
        try (DesktopHost host = new DesktopHost(home, assets, null)) {
            fails(IllegalStateException.class, () -> host.store("Settings"));
            check(Files.readString(data).equals("{PRIVATE broken"));
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "--check-lock".equals(args[0])) {
            Path folder = Path.of(args[1]);
            busy(folder.resolve("profile"), folder.resolve("assets"));
            return;
        }
        Path folder = Files.createTempDirectory("PRIVATE-host-");
        try { exercise(folder); }
        finally {
            try (var paths = Files.walk(folder)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println("PASS desktop profile locking, atomic stores, sessions, notes and pending transcript");
    }
}
