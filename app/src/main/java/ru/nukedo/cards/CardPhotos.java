package ru.nukedo.cards;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** Immutable, private JPEG files. A manifest reference is a content hash, never a path. */
public final class CardPhotos {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    private CardPhotos() {}

    public static File file(Context context, String reference) {
        if ("".equals(reference)) return null;
        if (reference == null || !reference.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Некорректная ссылка на фотографию.");
        return new File(new File(context.getFilesDir(), "photos"), reference + ".jpg");
    }

    public static String put(Context context, File jpeg) {
        return put(context,jpeg,null);
    }

    static String put(Context context, File jpeg, List<File> created) {
        File directory = new File(context.getFilesDir(), "photos");
        File temporary = null;
        try {
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
                throw new IOException("Не удалось создать каталог фотографий.");
            temporary = File.createTempFile("photo-", ".tmp", directory);
            String reference;
            try (InputStream input = new FileInputStream(jpeg); FileOutputStream out = new FileOutputStream(temporary)) {
                reference = copyPhoto(input, out);
                out.getFD().sync();
            }
            validateJpeg(temporary);
            synchronized (WalletStore.LOCK) {
                install(context,temporary,reference,created);
            }
            return reference;
        } catch (IOException ex) {
            throw new IllegalStateException("Не удалось сохранить фотографию карты.", ex);
        } finally {
            if (temporary != null && temporary.exists()) temporary.delete();
        }
    }

    // Called with WalletStore.LOCK held after hash and JPEG checks, on private app storage.
    static void install(Context context, File staged, String ref, List<File> created) throws IOException {
        File target = file(context,ref);
        if (target.isFile()) return;
        File directory = target.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("Не удалось создать каталог фотографий.");
        if (!staged.renameTo(target)) throw new IOException("Не удалось сохранить фотографию.");
        if (created != null) created.add(target);
    }

    static String copyPhoto(InputStream input, OutputStream out) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        byte[] buffer = new byte[16384];
        int size = 0, read;
        while ((read = input.read(buffer)) != -1) {
            size += read;
            if (size > MAX_BYTES) throw new IOException("Фото больше 8 МБ.");
            sha.update(buffer, 0, read);
            out.write(buffer, 0, read);
        }
        if (size == 0) throw new IOException("Пустая фотография.");
        char[] hex = "0123456789abcdef".toCharArray();
        StringBuilder text = new StringBuilder(64);
        for (byte b : sha.digest()) text.append(hex[(b & 255) >>> 4]).append(hex[b & 15]);
        return text.toString();
    }

    static void validateJpeg(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        if (!"image/jpeg".equals(options.outMimeType) || options.outWidth < 1 || options.outHeight < 1
                || options.outWidth > 8192 || options.outHeight > 8192
                || (long)options.outWidth * options.outHeight > 16_000_000L)
            throw new IOException("Некорректное изображение карты.");
        options.inJustDecodeBounds = false;
        options.inSampleSize = 8;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) throw new IOException("Не удалось прочитать фотографию.");
        bitmap.recycle();
    }
}
