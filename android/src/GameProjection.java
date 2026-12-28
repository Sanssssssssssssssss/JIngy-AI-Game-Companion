package cn.xiaojing.duo;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** One consent per session. Attach a surface only for visibility checks or requested stills. */
public final class GameProjection extends Service {
    private static final String CHANNEL = "game_projection";
    private static final String STOP = "cn.xiaojing.duo.STOP_PROJECTION";
    private static final AtomicInteger generation = new AtomicInteger();
    private static volatile GameProjection current;
    private static volatile WeakReference<Activity> foregroundOwner = new WeakReference<>(null);
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private int width = 960, height = 540, session;
    private volatile boolean visible;
    private volatile long revision;
    private Shot pending;
    private final Runnable retryProbe = this::probe;
    private final Runnable expireProbe = () -> { if (pending == null) detach(); };

    private static final class Shot {
        final CompletableFuture<Bitmap> result = new CompletableFuture<>();
        long revision;
    }

    private static void message(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show();
    }

    /** Called on the main thread, even if the service has not started yet. */
    static void foreground(Activity owner, boolean resumed) {
        if (!resumed && foregroundOwner.get() != owner) return;
        foregroundOwner = new WeakReference<>(resumed ? owner : null);
        GameProjection service = current;
        if (service != null) {
            service.suspend();
            if (resumed) service.probe();
        }
    }

    private boolean canCapture() {
        return current == this && session == generation.get() && foregroundOwner.get() != null;
    }

    // A surface-less VirtualDisplay can be OFF. Android only reports the selected
    // task's visibility once mirroring starts. This probe never acquires any pixels.
    private void probe() {
        if (!canCapture() || visible || reader != null) return;
        try {
            attach();
            main.postDelayed(expireProbe, 900);
        } catch (RuntimeException e) {
            shutdown();
        }
    }

    private void suspend() {
        visible = false;
        revision++;
        finishShot(pending, null);
        detach();
        main.removeCallbacks(retryProbe);
    }

    public static void request(Activity owner, int requestCode) {
        if (Build.VERSION.SDK_INT < 34) {
            message(owner, "此系统不支持单应用共享。");
            return;
        }
        if (active()) return;
        try {
            MediaProjectionManager manager = owner.getSystemService(MediaProjectionManager.class);
            message(owner, "请选择「单个应用」，再选择上屏的游戏或视频应用。若只有整个屏幕，请取消。");
            owner.startActivityForResult(manager.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForUserChoice()), requestCode);
        } catch (RuntimeException e) {
            message(owner, "无法打开系统的单应用共享选择器。");
        }
    }

    public static void start(Activity owner, int resultCode, Intent data) {
        if (Build.VERSION.SDK_INT < 34 || resultCode != Activity.RESULT_OK || data == null
                || owner.isFinishing() || owner.isDestroyed() || active()) return;
        // The public result token does not reveal whether the user picked a display or a task.
        int ticket = generation.incrementAndGet();
        MainActivity.showTouchDialog(new AlertDialog.Builder(owner)
                .setTitle("确认共享范围")
                .setMessage("只选择游戏或视频应用窗口。会把缩小的画面发到云端。若选择了整个屏幕或不确定，请取消。")
                .setNegativeButton("取消", null)
                .setPositiveButton("已选单个窗口", (dialog, which) -> {
                    if (generation.get() != ticket || owner.isFinishing() || owner.isDestroyed()) return;
                    try {
                        owner.startForegroundService(new Intent(owner, GameProjection.class)
                                .putExtra("session", ticket).putExtra("consent", data));
                    } catch (RuntimeException e) {
                        message(owner, "共享启动失败，请在小鲸前台重新选择。");
                    }
                }));
    }

    public static void stop(Activity owner) {
        generation.incrementAndGet();
        GameProjection service = current;
        if (service != null && Looper.myLooper() == Looper.getMainLooper()) service.suspend();
        owner.stopService(new Intent(owner, GameProjection.class));
    }

    static long version(){
        GameProjection service=current;
        return service!=null && service.visible && service.canCapture()?((long)service.session<<32)+service.revision:-1;
    }
    public static boolean active() {
        GameProjection service = current;
        return service != null && service.session == generation.get();
    }

    /** Call from a worker thread. No frame is retained between requests. */
    static final class Frame {
        final byte[] jpeg;
        final long version,captured,position;
        final ScreenSource source;
        Frame(byte[] jpeg,long version){this(jpeg,version,ScreenSource.game(null));}
        Frame(byte[] jpeg,long version,ScreenSource source){
            this(jpeg,version,source,android.os.SystemClock.elapsedRealtime(),-1);
        }
        Frame(byte[] jpeg,long version,long captured,long position){
            this(jpeg,version,ScreenSource.game(null),captured,position);
        }
        private Frame(byte[] jpeg,long version,ScreenSource source,long captured,long position){
            this.jpeg=jpeg;this.version=version;this.source=source;
            this.captured=captured;this.position=position;
        }
    }
    static Frame frame() { return frame(1400); }
    // Short background deadline bounds contention with a manual question.
    static synchronized Frame frame(int timeoutMs) {
        GameProjection service = current;
        if (service == null || !service.canCapture() || Looper.myLooper() == Looper.getMainLooper()) return null;
        Shot shot = new Shot();
        shot.revision = service.revision;
        service.main.post(() -> service.begin(shot));
        Bitmap image = null;
        try {
            image = shot.result.get(timeoutMs, TimeUnit.MILLISECONDS);
            if (image == null || !service.valid(shot)) return null;
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            if (!image.compress(Bitmap.CompressFormat.JPEG, 88, jpeg) || !service.valid(shot)) return null;
            return new Frame(jpeg.toByteArray(),((long)service.session<<32)+shot.revision);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) image.recycle();
            if (shot.result.complete(null)) service.main.post(() -> service.finishShot(shot, null));
        }
    }

    private boolean valid(Shot shot) {
        return canCapture() && visible && revision == shot.revision;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            shutdown();
            return START_NOT_STICKY;
        }
        int ticket = intent.getIntExtra("session", -1);
        if (ticket != generation.get() || Build.VERSION.SDK_INT < 34 || current != null) {
            if (current == null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        session = ticket;
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "应用窗口共享", NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop = PendingIntent.getService(this, 0,
                    new Intent(this, GameProjection.class).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification notification = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_view)
                    .setContentTitle("JIngy 小鲸 · 应用窗口共享")
                    .setContentText("按需读取窗口画面，点此停止共享")
                    .setOngoing(true).setContentIntent(stop)
                    .addAction(new Notification.Action.Builder(null, "停止共享", stop).build()).build();
            startForeground(701, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            Intent consent = intent.getParcelableExtra("consent", Intent.class);
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(Activity.RESULT_OK, consent);
            if (projection == null) throw new IllegalStateException();
            projection.registerCallback(callback, main);
            display = projection.createVirtualDisplay("XiaojingGame", width, height,
                    getResources().getDisplayMetrics().densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main);
            if (display == null) throw new IllegalStateException();
            current = this;
            probe();
        } catch (RuntimeException e) {
            message(this, "无法共享应用窗口，请重新授权。");
            shutdown();
        }
        return START_NOT_STICKY;
    }

    private final MediaProjection.Callback callback = new MediaProjection.Callback() {
        @Override public void onStop() { shutdown(); }

        @Override public void onCapturedContentVisibilityChanged(boolean isVisible) {
            if (!canCapture()) return;
            visible = isVisible;
            if (!isVisible) {
                revision++;
                finishShot(pending, null);
            }
            if (pending == null) {
                detach();
            } else if (reader != null) {
                read(reader);
            }
        }

        @Override public void onCapturedContentResize(int w, int h) {
            if (!canCapture() || display == null || w < 1 || h < 1) return;
            double scale = Math.min(1.0, 960.0 / Math.max(w, h));
            int newWidth = Math.max(1, (int) Math.round(w * scale));
            int newHeight = Math.max(1, (int) Math.round(h * scale));
            if (newWidth == width && newHeight == height) return;
            width = newWidth;
            height = newHeight;
            revision++;
            try {
                detach();
                display.resize(width, height, getResources().getDisplayMetrics().densityDpi);
                if (pending != null) attach();
                else probe();
            } catch (RuntimeException e) {
                shutdown();
            }
        }
    };

    private void begin(Shot shot) {
        if (!canCapture() || shot.revision != revision || pending != null || shot.result.isDone()) {
            shot.result.complete(null);
            return;
        }
        pending = shot;
        // Visibility callbacks describe transitions and may not repeat on surface attachment.
        try {
            if (reader == null) attach();
        } catch (RuntimeException e) {
            shutdown();
        }
    }

    private void attach() {
        main.removeCallbacks(retryProbe);
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(this::read, main);
        display.setSurface(reader.getSurface());
    }

    private void read(ImageReader source) {
        if (source != reader || pending == null || !visible || !canCapture()) return;
        Bitmap bitmap = null;
        try (Image image = source.acquireLatestImage()) {
            if (image == null) return;
            Image.Plane plane = image.getPlanes()[0];
            if (plane.getPixelStride() != 4 || image.getWidth() != width || image.getHeight() != height)
                throw new IllegalStateException();
            ByteBuffer pixels = plane.getBuffer();
            int row = width * 4;
            if (plane.getRowStride() != row) {
                ByteBuffer packed = ByteBuffer.allocate(row * height);
                for (int y = 0; y < height; y++) {
                    int offset = y * plane.getRowStride();
                    pixels.limit(offset + row).position(offset);
                    packed.put(pixels);
                }
                packed.flip();
                pixels = packed;
            }
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(pixels);
        } catch (RuntimeException e) {
            if (bitmap != null) bitmap.recycle();
            bitmap = null;
        }
        finishShot(pending, bitmap);
    }

    private void finishShot(Shot shot, Bitmap result) {
        if (shot == null || shot != pending) return;
        pending = null;
        shot.revision = revision;
        detach();
        if (!shot.result.complete(result) && result != null) result.recycle();
    }

    private void detach() {
        main.removeCallbacks(expireProbe);
        if (reader != null) {
            try { if (display != null) display.setSurface(null); } catch (RuntimeException ignored) {}
            reader.close();
            reader = null;
        }
        // Hidden tasks may become visible without a callback while detached.
        main.removeCallbacks(retryProbe);
        if (!visible && canCapture()) main.postDelayed(retryProbe, 3600);
    }

    private void shutdown() {
        release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void release() {
        if (current == this) current = null;
        suspend();
        if (display != null) {
            try { display.release(); } catch (RuntimeException ignored) {}
            display = null;
        }
        if (projection != null) {
            projection.unregisterCallback(callback);
            try { projection.stop(); } catch (RuntimeException ignored) {}
            projection = null;
        }
    }

    @Override public void onDestroy() {
        release();
        super.onDestroy();
    }
}
