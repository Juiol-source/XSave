package com.xsave.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny asynchronous thumbnail loader with an in-memory bitmap cache. */
final class ImageLoader {
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(12 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ImageLoader() {}

    static void load(final ImageView view, String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) {
            view.setTag(null);
            view.setImageDrawable(null);
            return;
        }
        final String url = sizedUrl(rawUrl);
        Bitmap cached = CACHE.get(url);
        if (cached != null) {
            view.setTag(url);
            view.setImageBitmap(cached);
            return;
        }
        view.setTag(url);
        view.setImageDrawable(null);
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                Bitmap bitmap = null;
                try {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(12_000);
                    conn.setReadTimeout(15_000);
                    conn.setRequestProperty("User-Agent", TwitterParser.USER_AGENT);
                    conn.setRequestProperty("Accept", "image/*,*/*");
                    conn.setRequestProperty("Referer", "https://x.com/");
                    try (InputStream in = conn.getInputStream()) {
                        bitmap = BitmapFactory.decodeStream(in);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
                if (bitmap == null) return;
                CACHE.put(url, bitmap);
                final Bitmap loaded = bitmap;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (url.equals(view.getTag())) {
                            view.setAlpha(0f);
                            view.setImageBitmap(loaded);
                            view.animate().alpha(1f).setDuration(160).start();
                        }
                    }
                });
            }
        });
    }

    private static String sizedUrl(String url) {
        if (url.contains("?")) return url;
        return url + "?name=medium";
    }
}
