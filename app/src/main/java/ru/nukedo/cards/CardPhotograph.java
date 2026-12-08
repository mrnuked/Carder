package ru.nukedo.cards;

import android.content.Context;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

final class CardPhotograph {
    private CardPhotograph() {}

    static File newInput(Context context) throws IOException {
        File directory = new File(context.getCacheDir(), "card-camera");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Недоступен каталог камеры");
        File raw = new File(directory, java.util.UUID.randomUUID() + ".jpg");
        if (!raw.createNewFile()) throw new IOException("Не удалось создать файл снимка");
        return raw;
    }

    static Bitmap load(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        if (options.outWidth < 16 || options.outHeight < 16) throw new IOException("Не удалось прочитать фотографию");
        int sample = 1;
        while (Math.max(options.outWidth, options.outHeight) / sample > 3200 ||
                (long) options.outWidth * options.outHeight / sample / sample > 4_800_000L) sample *= 2;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        Bitmap input = BitmapFactory.decodeFile(file.getPath(), options);
        if (input == null || input.getWidth() < 12 || input.getHeight() < 12)
            throw new IOException("Фотография слишком мала или имеет неизвестный формат");
        int exif = ExifInterface.ORIENTATION_NORMAL;
        try (FileInputStream stream = new FileInputStream(file)) {
            exif = new ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, exif);
        } catch (IOException ignored) { /* Many PNGs have no EXIF block. */ }
        Matrix transform = new Matrix();
        switch (exif) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: transform.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: transform.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: transform.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: transform.setRotate(90); transform.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: transform.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: transform.setRotate(90); transform.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_ROTATE_270: transform.setRotate(270); break;
            default: break;
        }
        Bitmap upright = transform.isIdentity() ? input : transformed(input, transform);
        if (upright != input) input.recycle();
        upright.setDensity(Bitmap.DENSITY_NONE);
        return upright;
    }

    private static Bitmap transformed(Bitmap input, Matrix transform) {
        return Bitmap.createBitmap(input, 0, 0, input.getWidth(), input.getHeight(), transform, true);
    }
    static float[] corners(Bitmap original) {
        return detect(original,true);
    }

    private static float[] detect(Bitmap original, boolean gallery) {
        float factor = 220f / Math.max(original.getWidth(), original.getHeight());
        int w = Math.max(1, Math.min(original.getWidth(), Math.round(original.getWidth()*factor)));
        int h = Math.max(1, Math.min(original.getHeight(), Math.round(original.getHeight()*factor)));
        Bitmap small = Bitmap.createScaledBitmap(original, w, h, true);
        int[] pixels = new int[w*h];
        small.getPixels(pixels, 0, w, 0, 0, w, h);
        if (small != original) small.recycle();
        return gallery ? CardOutline.gallery(pixels,w,h) : CardOutline.detect(pixels,w,h);
    }

    /** Restrict detection to the physical card the user placed in the stencil. */
    static void saveFramed(Bitmap image, float[] guide, File output) throws IOException {
        if (guide == null) {
            flatten(image, corners(image), output);
            return;
        }
        int w = image.getWidth(), h = image.getHeight();
        float gx = guide[2] - guide[0], gy = guide[3] - guide[1];
        int left = Math.max(0, (int)Math.floor(w * (guide[0] - gx * .15f)));
        int right = Math.min(w, (int)Math.ceil(w * (guide[2] + gx * .15f)));
        int top = Math.max(0, (int)Math.floor(h * (guide[1] - gy * .15f)));
        int bottom = Math.min(h, (int)Math.ceil(h * (guide[3] + gy * .15f)));
        int cw = right-left, ch = bottom-top;
        if (cw < 2 || ch < 2) throw new IOException("Слишком маленькая область карты");
        Bitmap search = Bitmap.createBitmap(image, left, top, cw, ch);
        try {
            // Validate and rectify in this crop's coordinates: a card filling the zoomed
            // viewfinder can occupy only a small fraction of the full sensor JPEG.
            float[] q = detect(search,false);
            float gw = gx*w/cw, gh = gy*h/ch;
            boolean cardEdges = !java.util.Arrays.equals(q,CardOutline.whole()) && CardOutline.valid(q)
                    && q[2]-q[0] > gw*.62f && q[4]-q[6] > gw*.62f
                    && q[7]-q[1] > gh*.62f && q[5]-q[3] > gh*.62f;
            if (!cardEdges) q = CardFraming.quad((guide[0]*w-left)/cw,(guide[1]*h-top)/ch,
                    (guide[2]*w-left)/cw,(guide[3]*h-top)/ch);
            flatten(search,q,output);
        } finally { if (search != image) search.recycle(); }
    }
    private static void flatten(Bitmap original, float[] corners, File output) throws IOException {
        if (!CardOutline.valid(corners)) throw new IOException("Проверьте положение четырёх углов");
        int w = original.getWidth(), h = original.getHeight();
        int[] size = CardOutline.outputSize(corners, w, h, 1600);
        float[] source = corners.clone();
        for (int i = 0; i < 8; i+=2) { source[i] *= w; source[i+1] *= h; }
        float[] target = {0,0, size[0],0, size[0],size[1], 0,size[1]};
        Matrix matrix = new Matrix();
        if (!matrix.setPolyToPoly(source,0,target,0,4)) throw new IOException("Не удалось выровнять карту");
        Bitmap result = Bitmap.createBitmap(size[0],size[1],Bitmap.Config.ARGB_8888);
        try {
            result.setDensity(Bitmap.DENSITY_NONE);
            Canvas canvas = new Canvas(result);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(original, matrix, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
            try (FileOutputStream stream = new FileOutputStream(output)) {
                if (!result.compress(Bitmap.CompressFormat.JPEG, 91, stream)) throw new IOException("Ошибка сохранения снимка");
            }
        } finally { result.recycle(); }
    }
}
