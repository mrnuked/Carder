package ru.nukedo.cards;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.File;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Decode only the resolution needed by the view, off the scrolling thread. */
final class PhotoImages {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(2, 2, 20, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    private static final LruCache<String,Bitmap> CACHE = new LruCache<String,Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };

    static void clear(ImageView target) {
        Object pending = target.getTag();
        if (pending instanceof Runnable) WORK.remove((Runnable)pending);
        target.setTag(null);
        target.setImageDrawable(null);
    }

    static void show(ImageView target, File file, int maxEdge) {
        load(target, file, maxEdge, null);
    }

    static void showArtwork(ImageView target, File file, String merchant) {
        load(target, file, 720, merchant == null ? "" : merchant);
    }

    private static final LruCache<String,Integer> EDITIONS = new LruCache<>(160);

    private static void load(ImageView target, File file, int maxEdge, String merchant) {
        if (file == null) { clear(target); return; }
        String path = file.getAbsolutePath();
        String key = path + ":" + maxEdge + (merchant == null ? "" : ":art:" + merchant);
        Object tag = target.getTag();
        if (key.equals(tag) || tag instanceof Request && key.equals(((Request)tag).key)) return;
        clear(target);
        Integer edition = EDITIONS.get(key);
        if (edition != null) {
            target.setTag(key);
            target.setImageResource(edition);
            return;
        }
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            target.setTag(key);
            target.setImageBitmap(cached);
            return;
        }
        Request task = new Request(target, path, key, maxEdge, merchant);
        target.setTag(task);
        WORK.execute(task);
    }

    private static final class Request implements Runnable {
        final ImageView target;
        final String path, key;
        final int maxEdge;
        final String merchant;
        int edition;

        Request(ImageView target, String path, String key, int maxEdge, String merchant) {
            this.target = target;
            this.path = path;
            this.key = key;
            this.maxEdge = maxEdge;
            this.merchant = merchant;
        }

        @Override public void run() {
            Bitmap bitmap = CACHE.get(key);
            if (bitmap == null) {
                bitmap = decode();
                if (bitmap != null) CACHE.put(key,bitmap);
            }
            Bitmap result = bitmap;
            MAIN.post(() -> {
                if (this == target.getTag()) {
                    target.setTag(result == null && edition == 0 ? null : key);
                    if (edition == 0) target.setImageBitmap(result);
                    else target.setImageResource(edition);
                }
            });
        }

        private Bitmap decode() {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path,opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize >= 2*maxEdge) opts.inSampleSize *= 2;
            opts.inJustDecodeBounds = false;
            Bitmap source = BitmapFactory.decodeFile(path,opts);
            if (merchant == null || source == null) return source;
            try {
                edition = ClubArtwork.match(source, merchant);
                if (edition != 0) { EDITIONS.put(key, edition); return null; }
                return FlatArtwork.render(source, maxEdge);
            }
            finally { source.recycle(); }
        }
    }
}
