package com.xsave.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service that downloads an MP4, optionally converts it to a real
 * GIF, and publishes the result into the system gallery through MediaStore.
 * One task runs at a time; the next queued task starts immediately afterwards.
 */
public final class DownloadService extends Service {
    public static final String ACTION_START = "com.xsave.app.action.START_DOWNLOAD";
    public static final String ACTION_EVENT = "com.xsave.app.action.DOWNLOAD_EVENT";

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_FORMAT = "format"; // "mp4" or "gif"
    public static final String EXTRA_NAME = "name";

    public static final String EVENT_STATE = "state";
    public static final String EVENT_TITLE = "title";
    public static final String EVENT_DETAIL = "detail";
    public static final String EVENT_PROGRESS = "progress";
    public static final String EVENT_INDETERMINATE = "indeterminate";
    public static final String EVENT_FORMAT = "format";
    public static final String EVENT_FILE = "file";

    public static final String STATE_STARTED = "started";
    public static final String STATE_PROGRESS = "progress";
    public static final String STATE_DONE = "done";
    public static final String STATE_ERROR = "error";

    private static final String CHANNEL_ID = "xsaver_downloads";
    private static final int NOTIF_PROGRESS = 1001;
    private static final int NOTIF_DONE = 1002;
    private static final int NOTIF_ERROR = 1003;
    private static final String ALBUM_FOLDER = "XSaver";
    private static final long MAX_DOWNLOAD_BYTES = 2L * 1024 * 1024 * 1024;

    public static volatile boolean active = false;
    public static volatile String activeTitle = "";
    public static volatile String activeDetail = "";
    public static volatile int activeProgress = 0;
    public static volatile boolean activeIndeterminate = true;

    private final Object lock = new Object();
    private final ArrayDeque<Task> queue = new ArrayDeque<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean workerRunning = false;
    private int lastStartId = 0;
    private NotificationManager notificationManager;
    private long lastNotifyAt = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        ensureChannel();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String url = intent.getStringExtra(EXTRA_URL);
        String format = intent.getStringExtra(EXTRA_FORMAT);
        String name = intent.getStringExtra(EXTRA_NAME);
        if (url == null || url.isEmpty() || !(("mp4".equals(format)) || "gif".equals(format))) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,100}")) {
            name = "x_media";
        }

        Task task = new Task(url, format, name);
        boolean startWorker = false;
        synchronized (lock) {
            lastStartId = startId;
            queue.add(task);
            if (!workerRunning) {
                workerRunning = true;
                startWorker = true;
            }
        }

        // Every startForegroundService() call needs a quick startForeground().
        String fgTitle = active ? activeTitle : "准备保存…";
        String fgDetail = active ? activeDetail : task.fileName();
        int fgProgress = active ? activeProgress : 0;
        boolean fgIndeterminate = !active || activeIndeterminate;
        try {
            startForeground(NOTIF_PROGRESS,
                    progressNotification(fgTitle, fgDetail, fgProgress, fgIndeterminate),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (RuntimeException e) {
            // If the system rejects foreground promotion, the task still fails
            // cleanly below instead of crashing the whole app.
        }

        if (startWorker) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    drainQueue();
                }
            });
        }
        return START_NOT_STICKY;
    }

    private void drainQueue() {
        while (true) {
            Task task;
            synchronized (lock) {
                task = queue.poll();
                if (task == null) {
                    workerRunning = false;
                    active = false;
                    int stopId = lastStartId;
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf(stopId);
                    return;
                }
            }
            active = true;
            try {
                processTask(task);
            } catch (Throwable error) {
                failTask(task, friendlyError(error));
            } finally {
                active = false;
            }
        }
    }

    private void processTask(Task task) {
        String targetName = task.fileName();
        String tempBase = "xsaver_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 10000);
        File sourceFile = new File(getCacheDir(), tempBase + ".mp4");
        File gifFile = new File(getCacheDir(), tempBase + ".gif");
        File remuxFile = new File(getCacheDir(), tempBase + ".remux.mp4");
        try {
            final boolean gifOutput = "gif".equals(task.format);
            if (gifOutput) {
                publishProgress(STATE_PROGRESS, "正在下载 GIF 素材…", task.fileName(), 0, true);
            } else {
                publishProgress(STATE_PROGRESS, "正在保存视频…", task.fileName(), 0, true);
            }

            final int downloadShare = gifOutput ? 55 : 96;
            download(task.url, sourceFile, new ProgressCallback() {
                @Override
                public void onProgress(int percent) {
                    int mapped;
                    boolean indeterminate;
                    if (percent < 0) {
                        mapped = 0;
                        indeterminate = true;
                    } else {
                        mapped = (int) Math.round(percent * downloadShare / 100.0);
                        indeterminate = false;
                    }
                    String title = gifOutput ? "正在下载 GIF 素材…" : "正在保存视频…";
                    publishProgress(STATE_PROGRESS, title, targetName, mapped, indeterminate);
                }
            });

            if (sourceFile.length() < 1024) {
                throw new IOException("下载的内容为空，请重新解析推文后再试");
            }

            if (gifOutput) {
                publishProgress(STATE_PROGRESS, "正在转换 GIF…", targetName, 55, false);
                final long[] lastBroadcastPercent = {-1};
                VideoToGifConverter.convert(DownloadService.this, sourceFile.getAbsolutePath(), gifFile,
                        new VideoToGifConverter.ProgressListener() {
                            @Override
                            public void onProgress(int percent) {
                                int mapped = 55 + (int) Math.round(percent * 43.0 / 100.0);
                                if (percent != lastBroadcastPercent[0]) {
                                    lastBroadcastPercent[0] = percent;
                                    publishProgress(STATE_PROGRESS, "正在转换 GIF…",
                                            targetName, mapped, false);
                                }
                            }
                        });
                if (gifFile.length() < 32) {
                    throw new IOException("GIF 生成失败，请尝试保存 MP4");
                }
                publishProgress(STATE_PROGRESS, "正在保存到相册…", targetName, 99, false);
                Uri uri = saveToGallery(gifFile, task.fileName(), "image/gif", true);
                finishSuccess(task, uri, "image/gif");
            } else {
                File fileToSave = sourceFile;
                if (isGifClassMp4(task.url)) {
                    // X's tweet_video MP4s use a special container that WeChat
                    // and several galleries reject. Remux to a standard MP4.
                    publishProgress(STATE_PROGRESS, "正在生成通用 MP4…", targetName, 97, false);
                    try {
                        Mp4Remuxer.remux(sourceFile, remuxFile);
                        if (remuxFile.length() < 1024) {
                            throw new IOException("转换后的 MP4 为空");
                        }
                        fileToSave = remuxFile;
                    } catch (Throwable remuxError) {
                        CrashLog.writeText(DownloadService.this, "xsave-mp4-remux",
                                CrashLog.stackTrace(remuxError));
                        throw new IOException("MP4 兼容转换失败，请改用「保存 GIF」", remuxError);
                    }
                }
                publishProgress(STATE_PROGRESS, "正在保存到相册…", targetName, 99, false);
                Uri uri = saveToGallery(fileToSave, task.fileName(), "video/mp4", false);
                finishSuccess(task, uri, "video/mp4");
            }
        } catch (Throwable error) {
            failTask(task, friendlyError(error));
        } finally {
            deleteQuietly(sourceFile);
            deleteQuietly(gifFile);
            deleteQuietly(remuxFile);
        }
    }

    private void finishSuccess(Task task, Uri uri, String mime) {
        String fileName = task.fileName();
        active = false;
        activeTitle = "已保存到相册";
        activeDetail = fileName;
        activeProgress = 100;
        activeIndeterminate = false;
        sendEvent(STATE_DONE, "已保存到相册", fileName, 100, false, uri.toString());
        notifyResult(NOTIF_DONE, "已保存到相册", fileName, true);
        lastNotifyAt = 0L;
    }

    private void failTask(Task task, String message) {
        active = false;
        activeTitle = "保存失败";
        activeDetail = message;
        activeProgress = -1;
        activeIndeterminate = false;
        sendEvent(STATE_ERROR, "保存失败", message, -1, false, null);
        notifyResult(NOTIF_ERROR, "保存失败", message, false);
        lastNotifyAt = 0L;
    }

    private void publishProgress(String state, String title, String detail, int progress,
                                 boolean indeterminate) {
        active = true;
        activeTitle = title;
        activeDetail = detail;
        activeProgress = progress;
        activeIndeterminate = indeterminate;
        sendEvent(state, title, detail, progress, indeterminate, null);
        long now = System.currentTimeMillis();
        if (now - lastNotifyAt >= 250 || progress == 0 || progress >= 99) {
            lastNotifyAt = now;
            try {
                notificationManager.notify(NOTIF_PROGRESS,
                        progressNotification(title, detail, progress, indeterminate));
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void sendEvent(String state, String title, String detail, int progress,
                           boolean indeterminate, String file) {
        Intent event = new Intent(ACTION_EVENT);
        event.setPackage(getPackageName());
        event.putExtra(EVENT_STATE, state);
        event.putExtra(EVENT_TITLE, title);
        event.putExtra(EVENT_DETAIL, detail);
        event.putExtra(EVENT_PROGRESS, progress);
        event.putExtra(EVENT_INDETERMINATE, indeterminate);
        if (file != null) event.putExtra(EVENT_FILE, file);
        sendBroadcast(event);
    }

    private void download(String url, File destination, ProgressCallback callback) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(20_000);
            conn.setReadTimeout(60_000);
            conn.setRequestProperty("User-Agent", TwitterParser.USER_AGENT);
            conn.setRequestProperty("Referer", "https://x.com/");
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new DownloadHttpException(code);
            }
            String contentType = conn.getContentType();
            if (contentType != null && (contentType.startsWith("text/")
                    || contentType.contains("json"))) {
                throw new IOException("媒体链接已失效，请重新解析推文");
            }
            long total = conn.getContentLengthLong();
            long received = 0;
            long lastCallback = 0;
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(destination), 128 * 1024)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    received += read;
                    if (received > MAX_DOWNLOAD_BYTES) {
                        throw new IOException("文件过大，无法保存");
                    }
                    long now = System.currentTimeMillis();
                    if (callback != null && now - lastCallback >= 180) {
                        lastCallback = now;
                        if (total > 0) {
                            callback.onProgress((int) Math.min(100, received * 100 / total));
                        } else {
                            callback.onProgress(-1);
                        }
                    }
                }
            }
            if (total > 0 && received != total) {
                throw new IOException("下载不完整，请检查网络后重试");
            }
            if (callback != null) callback.onProgress(100);
        } catch (UnknownHostException e) {
            throw e;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private Uri saveToGallery(File file, String displayName, String mime, boolean isGif)
            throws IOException {
        ContentResolver resolver = getContentResolver();
        String relativePath = (isGif ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_MOVIES)
                + "/" + ALBUM_FOLDER;
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri collection = isGif ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        Uri uri = null;
        try {
            uri = resolver.insert(collection, values);
            if (uri == null) throw new IOException("系统相册拒绝写入文件");
            try (InputStream in = new java.io.FileInputStream(file);
                 OutputStream out = resolver.openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("系统相册拒绝写入文件");
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return uri;
        } catch (IOException e) {
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Exception ignored) {
                }
            }
            throw e;
        } catch (RuntimeException e) {
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Exception ignored) {
                }
            }
            throw new IOException("写入系统相册失败，请检查剩余存储空间", e);
        }
    }

    private static boolean isGifClassMp4(String url) {
        try {
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            String path = uri.getPath();
            return host != null && host.equalsIgnoreCase("video.twimg.com")
                    && path != null && path.startsWith("/tweet_video/");
        } catch (Exception e) {
            return false;
        }
    }

    private String friendlyError(Throwable error) {
        if (error instanceof DownloadHttpException) {
            int code = ((DownloadHttpException) error).status;
            if (code == 403 || code == 404) return "媒体链接已失效，请重新解析推文后再试";
            if (code == 429) return "下载请求过于频繁，请稍后再试";
            if (code >= 500) return "下载服务暂时不可用，请稍后再试";
            return "下载失败（HTTP " + code + "）";
        }
        if (error instanceof UnknownHostException) {
            return "网络连接失败，请检查网络 / VPN 后再试";
        }
        if (error instanceof SocketTimeoutException) {
            return "下载超时，请检查网络后重试";
        }
        if (error instanceof IOException) {
            String message = error.getMessage();
            if (message != null && !message.isEmpty()) return message;
            return "保存失败，请检查网络后重试";
        }
        if (error instanceof OutOfMemoryError) {
            return "内存不足，无法完成转换，请尝试保存 MP4";
        }
        return "保存失败，请稍后重试";
    }

    private Notification progressNotification(String title, String detail, int progress,
                                              boolean indeterminate) {
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setContentTitle(title)
                .setContentText(detail)
                .setContentIntent(openAppIntent())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setProgress(100, Math.max(0, Math.min(100, progress)), indeterminate)
                .build();
    }

    private Notification resultNotification(String title, String detail, boolean success) {
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(new Notification.BigTextStyle().bigText(detail))
                .setContentIntent(openAppIntent())
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();
    }

    private PendingIntent openAppIntent() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void notifyResult(int id, String title, String detail, boolean success) {
        try {
            notificationManager.notify(id, resultNotification(title, detail, success));
        } catch (RuntimeException ignored) {
        }
    }

    private void ensureChannel() {
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "下载与转换",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("显示保存视频和 GIF 的进度与结果");
        channel.setShowBadge(false);
        notificationManager.createNotificationChannel(channel);
    }

    private static void deleteQuietly(File file) {
        try {
            if (file != null && file.exists()) file.delete();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        active = false;
        super.onDestroy();
    }

    private interface ProgressCallback {
        void onProgress(int percent);
    }

    private static final class Task {
        final String url;
        final String format;
        final String name;

        Task(String url, String format, String name) {
            this.url = url;
            this.format = format;
            this.name = name;
        }

        String fileName() {
            return name + ("gif".equals(format) ? ".gif" : ".mp4");
        }
    }

    private static final class DownloadHttpException extends IOException {
        final int status;

        DownloadHttpException(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }
}
