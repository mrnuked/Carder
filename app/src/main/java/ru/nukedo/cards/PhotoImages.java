package ru.nukedo.cards;

import android.content.Context;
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
    // Keep ordinary photos independent and never hold two full tracing workspaces at once.
    private static final ThreadPoolExecutor PHOTOS = new ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    private static final ThreadPoolExecutor ARTWORK = new ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    private static final LruCache<String,Image> CACHE = new LruCache<String,Image>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Image value) {
            if (value.photo != null) return value.photo.getAllocationByteCount();
            return value.cover != null ? value.cover.cacheBytes() : 256;
        }
    };

    private static final class Image {
        final Bitmap photo;
        final VectorCover cover;
        final int resource;

        Image(Bitmap photo, VectorCover cover, int resource) {
            this.photo = photo;
            this.cover = cover;
            this.resource = resource;
        }

        void bind(ImageView target) {
            if (resource != 0) target.setImageResource(resource);
            else if (cover != null) target.setImageDrawable(cover.drawable());
            else target.setImageBitmap(photo);
        }
    }

    static void clear(ImageView target) {
        Object pending = target.getTag();
        if (pending instanceof Request) ((Request)pending).worker().remove((Request)pending);
        target.setTag(null);
        target.setImageDrawable(null);
    }

    static void show(ImageView target, File file, int maxEdge) {
        load(target, file, maxEdge, -1);
    }

    static void showArtwork(ImageView target, File file, String merchant) {
        load(target, file, 1600, ClubArtwork.candidate(merchant == null ? "" : merchant));
    }

    private static void load(ImageView target, File file, int maxEdge, int candidate) {
        if (file == null) { clear(target); return; }
        String path = file.getAbsolutePath();
        String key = path + ":" + maxEdge + ":" + candidate;
        Object tag = target.getTag();
        if (key.equals(tag) || tag instanceof Request && key.equals(((Request)tag).key)) return;
        clear(target);
        Image cached = CACHE.get(key);
        if (cached != null) {
            target.setTag(key);
            cached.bind(target);
            return;
        }
        Request task = new Request(target, path, key, maxEdge, candidate);
        target.setTag(task);
        task.worker().execute(task);
    }

    private static final class Request implements Runnable {
        final ImageView target;
        final Context context;
        final String path, key;
        final int maxEdge;
        final int candidate;

        Request(ImageView target, String path, String key, int maxEdge, int candidate) {
            this.target = target;
            this.context = target.getContext().getApplicationContext();
            this.path = path;
            this.key = key;
            this.maxEdge = maxEdge;
            this.candidate = candidate;
        }

        ThreadPoolExecutor worker() { return candidate < 0 ? PHOTOS : ARTWORK; }

        @Override public void run() {
            Image image = CACHE.get(key);
            if (image == null) {
                image = decode();
                if (image != null) CACHE.put(key,image);
            }
            Image result = image;
            MAIN.post(() -> {
                if (this == target.getTag()) {
                    target.setTag(result == null ? null : key);
                    if (result != null) result.bind(target);
                }
            });
        }

        private Image decode() {
            CoverCache disk = candidate < 0 ? null
                    : CoverCache.forPhoto(context.getFilesDir(), context.getCacheDir(), new File(path));
            if (candidate == 0 && disk != null) {
                VectorCover saved = disk.read(VectorCover::readFrom);
                if (saved != null) return new Image(null,saved,0);
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path,opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize >= 2*maxEdge ||
                    candidate>=0 && (long)(opts.outWidth/opts.inSampleSize)*(opts.outHeight/opts.inSampleSize)>4_800_000L)
                opts.inSampleSize *= 2;
            opts.inJustDecodeBounds = false;
            Bitmap source = BitmapFactory.decodeFile(path,opts);
            if (source == null) return null;
            if (candidate < 0) return new Image(source,null,0);
            try {
                int edition = ClubArtwork.match(source, candidate);
                if (edition != 0) return new Image(null,null,edition);
                // A renamed card can now match an edition. Check it before reusing a drawing.
                if (candidate != 0 && disk != null) {
                    VectorCover saved = disk.read(VectorCover::readFrom);
                    if (saved != null) return new Image(null,saved,0);
                }
                VectorCover cover = FlatArtwork.trace(source,maxEdge);
                if (disk != null) disk.write(cover::writeTo);
                return new Image(null,cover,0);
            }
            finally { source.recycle(); }
        }
    }
}
