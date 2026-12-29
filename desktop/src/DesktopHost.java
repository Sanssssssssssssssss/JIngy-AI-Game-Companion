package cn.xiaojing.duo;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.json.JSONTokener;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** A single desktop profile. Credentials belong to the caller, never to the stores. */
final class DesktopHost implements AgentHost, AutoCloseable {
    private static final String STORAGE = "无法安全读写本地资料，请检查目录权限和可用空间。";
    private static final String BUSY = "另一扇窗口正在使用这份本地资料。";
    private static final long START = System.nanoTime(), EPOCH = System.currentTimeMillis();
    // On some systems closing a second descriptor releases all of this process's locks.
    private static final Set<Path> OPEN = ConcurrentHashMap.newKeySet();
    private final Path root, assets, files, preferences;
    private final FileLock lease;
    private final Map<String, Store> stores = new HashMap<>();
    private Provider connection;
    private volatile boolean closed;

    DesktopHost(Path home, Path assets, Provider provider) throws IOException {
        try {
            this.assets = assets.toAbsolutePath().normalize();
            Path parent = home.toAbsolutePath().normalize();
            Path ancestor = parent;
            while (Files.notExists(ancestor, NOFOLLOW_LINKS)) ancestor = ancestor.getParent();
            checkPath(ancestor, true);
            Files.createDirectories(parent);
            checkPath(parent, true);
            root = parent.resolve("private");
            privateDirectory(root);
        } catch (IOException | RuntimeException failure) {
            throw new IOException(STORAGE);
        }
        if (!OPEN.add(root)) throw new IOException(BUSY);
        FileChannel channel = null;
        try {
            Path path = root.resolve("session.lock");
            if (Files.exists(path, NOFOLLOW_LINKS)) checkPath(path, false);
            channel = FileChannel.open(path, CREATE, WRITE, NOFOLLOW_LINKS);
            lease = channel.tryLock();
            if (lease == null) throw new OverlappingFileLockException();
            preferences = directory("stores");
            files = directory("files");
            // Backlog receives a File, so check its existing descendants before handing it off.
            Files.walkFileTree(files, new SimpleFileVisitor<>() {
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    checkPath(dir, true);
                    return FileVisitResult.CONTINUE;
                }
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    checkPath(file, false);
                    return FileVisitResult.CONTINUE;
                }
            });
            connection = provider;
        } catch (IOException | RuntimeException failure) {
            if (channel != null) try { channel.close(); } catch (IOException ignored) {}
            OPEN.remove(root);
            throw new IOException(failure instanceof OverlappingFileLockException ? BUSY : STORAGE);
        }
    }

    private static void checkPath(Path path, boolean directory) throws IOException {
        BasicFileAttributes attr = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (attr.isSymbolicLink() || attr.isOther()
                || !(directory ? attr.isDirectory() : attr.isRegularFile()) || !path.equals(path.toRealPath()))
            throw new IOException();
    }

    private static void privateDirectory(Path dir) throws IOException {
        UserPrincipal user = dir.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        boolean posix = Files.getFileStore(dir.getParent()).supportsFileAttributeView("posix");
        Set<PosixFilePermission> ownerOnly = PosixFilePermissions.fromString("rwx------");
        if (Files.notExists(dir, NOFOLLOW_LINKS)) {
            // Installing the Windows ACL at creation also suppresses broad inherited grants.
            FileAttribute<List<AclEntry>> acl = new FileAttribute<>() {
                public String name() { return "acl:acl"; }
                public List<AclEntry> value() {
                    return List.of(AclEntry.newBuilder().setPrincipal(user).setType(AclEntryType.ALLOW)
                            .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                            .setFlags(AclEntryFlag.DIRECTORY_INHERIT, AclEntryFlag.FILE_INHERIT).build());
                }
            };
            try {
                Files.createDirectory(dir, posix ? PosixFilePermissions.asFileAttribute(ownerOnly) : acl);
            } catch (FileAlreadyExistsException raced) { /* Check the winner's permissions below. */ }
        }
        checkPath(dir, true);
        if (posix) {
            if (!Files.getOwner(dir).equals(user) || !Files.getPosixFilePermissions(dir).equals(ownerOnly))
                throw new IOException();
        } else {
            AclFileAttributeView view = Files.getFileAttributeView(dir, AclFileAttributeView.class, NOFOLLOW_LINKS);
            if (view == null) throw new IOException();
            for (AclEntry entry : view.getAcl())
                if (entry.type() == AclEntryType.ALLOW && !entry.principal().equals(user)) throw new IOException();
        }
    }

    private Path directory(String name) throws IOException {
        Path dir = root.resolve(name);
        if (Files.notExists(dir, NOFOLLOW_LINKS)) Files.createDirectory(dir);
        checkPath(dir, true);
        return dir;
    }

    public long elapsedRealtime() {
        // Keep a positive time base for restored conversations even just after process start.
        return EPOCH + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - START);
    }
    public long revision() { return closed ? 1 : 0; }
    public synchronized Provider provider() throws IOException {
        if (connection == null) throw new IOException("尚未设置可用连接。");
        return connection;
    }
    public synchronized InputStream asset(String name) throws IOException {
        if (!closed && ("persona.txt".equals(name) || "pinyin.js".equals(name))) {
            try {
                Path file = assets.resolve(name);
                checkPath(file, false);
                return Files.newInputStream(file, NOFOLLOW_LINKS);
            } catch (IOException | RuntimeException ignored) {}
        }
        throw new IOException("无法打开内置资源。");
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("本地资料已关闭。");
    }
    public synchronized File files() { requireOpen(); return files.toFile(); }
    public synchronized AgentStore store(String name) {
        requireOpen();
        if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"))
            throw new IllegalArgumentException("无效的存储名称。");
        return stores.computeIfAbsent(name, Store::new);
    }

    private final class Store implements AgentStore {
        private final Path path;
        private volatile Map<String,Object> values;

        Store(String name) {
            // Distinct names stay distinct on case-insensitive filesystems.
            path = preferences.resolve(HexFormat.of().formatHex(name.getBytes(UTF_8)) + ".json");
            Map<String,Object> loaded = new HashMap<>();
            try {
                checkPath(preferences, true);
                if (!Files.notExists(path, NOFOLLOW_LINKS)) {
                    checkPath(path, false);
                    JSONTokener input = new JSONTokener(Files.readString(path, UTF_8));
                    JSONObject json = new JSONObject(input);
                    if (input.nextClean() != 0) throw new IOException();
                    for (String key : json.keySet()) {
                        Object value = json.get(key);
                        if (value instanceof Integer i) value = i.longValue();
                        if (!(value instanceof String || value instanceof Long)) throw new IOException();
                        loaded.put(key, value);
                    }
                }
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException(STORAGE);
            }
            values = loaded;
        }

        public String getString(String key, String fallback) {
            requireOpen();
            return values.get(key) instanceof String s ? s : fallback;
        }
        public long getLong(String key, long fallback) {
            requireOpen();
            return values.get(key) instanceof Long i ? i : fallback;
        }
        public Editor edit() {
            requireOpen();
            return new Editor() {
                final Map<String,Object> pending = new HashMap<>();
                public Editor putString(String k, String v) { pending.put(Objects.requireNonNull(k), v); return this; }
                public Editor putLong(String k, long v) { pending.put(Objects.requireNonNull(k), v); return this; }
                public Editor remove(String k) { return putString(k, null); }
                public void apply() {
                    synchronized (DesktopHost.this) {
                        requireOpen();
                        if (pending.isEmpty()) return;
                        Map<String,Object> next = new HashMap<>(values);
                        pending.forEach((k,v) -> { if (v == null) next.remove(k); else next.put(k,v); });
                        save(next);
                        values = next;
                        pending.clear();
                    }
                }
            };
        }

        private void save(Map<String,Object> next) {
            Path temp = null;
            try {
                checkPath(preferences, true);
                if (Files.exists(path, NOFOLLOW_LINKS)) checkPath(path, false);
                temp = Files.createTempFile(preferences, "edit-", ".tmp");
                ByteBuffer data = UTF_8.encode(new JSONObject(next).toString());
                try (FileChannel file = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                    while (data.hasRemaining()) file.write(data);
                    file.force(true);
                }
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException failure) {
                if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException | RuntimeException ignored) {}
                throw new IllegalStateException(STORAGE);
            }
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        // Do not give a second window the profile while the first is still writing it.
        if (!Backlog.awaitIdle(3000)) throw new IllegalStateException("本地记录仍在写入，请稍后再关闭。");
        closed = true;
        connection = null;
        stores.clear();
        try { lease.channel().close(); }
        catch (IOException failure) { throw new IllegalStateException(STORAGE); }
        finally { OPEN.remove(root); }
    }
}
