package ru.nukedo.cards;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AtomicFile;

import com.googlecode.tesseract.android.TessBaseAPI;
import com.googlecode.tesseract.android.ResultIterator;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ResultPoint;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.common.GlobalHistogramBinarizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.EnumSet;

/** Call from a worker thread with the perspective-corrected, upright card back. */
public final class BackRecognition {
    public static final class Result {
        public final String text, pin, format, value, warning;

        private Result(String text, String pin, com.google.zxing.Result barcode, String warning) {
            this.text = text;
            this.pin = pin;
            this.format = barcode == null ? "" : barcode.getBarcodeFormat().name();
            this.value = barcode == null ? "" : barcode.getText();
            this.warning = warning;
        }
    }

    private BackRecognition() {}

    static Result recognize(Context context, File back, File front) throws IOException {
        Result result = null;
        if (back != null) {
            try { result = recognize(context,back); }
            catch (IOException unreadable) { if (front == null) throw unreadable; }
        }
        if (result != null && !result.value.isEmpty() && !TransferCodec.isTransfer(result.value)) return result;
        if (front == null) return result;
        try {
            Bitmap photo = loadPhoto(front,false);
            try {
                com.google.zxing.Result code = readBarcode(luminance(photo),photo.getWidth(),photo.getHeight());
                if (code != null && !TransferCodec.isTransfer(code.getText())) {
                    return new Result(result == null ? "" : result.text, result == null ? "" : result.pin, code,
                            result == null ? "" : result.warning);
                }
            } finally { photo.recycle(); }
        } catch (IOException unreadableFront) {
            if (result == null) throw unreadableFront;
        }
        return result;
    }

    private static Bitmap loadPhoto(File correctedJpeg, boolean mutable) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(correctedJpeg.getAbsolutePath(), options);
        if (options.outWidth < 1 || options.outHeight < 1) throw new IOException("Не удалось открыть снимок оборота.");
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 2400)
            options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        options.inMutable = mutable;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap photo = BitmapFactory.decodeFile(correctedJpeg.getAbsolutePath(), options);
        if (photo == null) throw new IOException("Не удалось прочитать снимок карты.");
        return photo;
    }

    public static Result recognize(Context context, File correctedJpeg) throws IOException {
        Bitmap photo = loadPhoto(correctedJpeg,true);
        try {
            byte[] gray = luminance(photo);
            int width = photo.getWidth(), height = photo.getHeight();
            com.google.zxing.Result code = readBarcode(gray, width, height);
            if (code != null && code.getBarcodeFormat() != BarcodeFormat.QR_CODE) {
                Rect bars = barcodeStripes(gray, width, height, code.getResultPoints());
                if (bars != null) {
                    // This is the OCR-only bitmap. The saved back and its printed number retain every pixel.
                    Paint paper = new Paint();
                    paper.setColor(Color.WHITE);
                    new Canvas(photo).drawRect(bars, paper);
                }
            }
            try {
                String text = recognizeText(context, photo);
                String warning = text.isEmpty() ? "Текст на обороте не распознан. Можно заполнить его вручную." : "";
                return new Result(text, PrintedPin.from(text), code, warning);
            } catch (IOException | RuntimeException | LinkageError unavailable) {
                return new Result("", "", code, "Не удалось распознать текст. Можно заполнить его вручную.");
            }
        } finally {
            photo.recycle();
        }
    }

    private static byte[] luminance(Bitmap photo) {
        int w = photo.getWidth(), h = photo.getHeight();
        byte[] gray = new byte[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            photo.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int rgb = row[x];
                gray[y*w+x] = (byte)(((rgb >> 16 & 255) + 2 * (rgb >> 8 & 255) + (rgb & 255)) / 4);
            }
        }
        return gray;
    }

    private static Rect barcodeStripes(byte[] gray, int w, int h, ResultPoint[] points) {
        if (points == null || points.length < 2) return null;
        ResultPoint a = points[0], b = points[1];
        if (Math.abs(a.getY() - b.getY()) > 2) return null;
        int y = Math.round(a.getY());
        int left = Math.round(Math.min(a.getX(), b.getX())), right = Math.round(Math.max(a.getX(), b.getX()));
        if (y < 0 || y >= h || left < 0 || right >= w || right - left < 40) return null;
        int min = 255, max = 0;
        for (int x = left; x <= right; x++) {
            int v = gray[y*w+x] & 255;
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        if (max - min < 48) return null;
        int threshold = (min+max)/2;
        int transitions = 0;
        for (int x = left + 1; x <= right; x++)
            if (((gray[y*w+x] & 255) < threshold) != ((gray[y*w+x-1] & 255) < threshold)) transitions++;
        if (transitions < 20) return null;
        int top = y, bottom = y;
        while (top > 0 && sameStripeRow(gray, w, left, right, y, top-1, threshold)) top--;
        while (bottom+1 < h && sameStripeRow(gray, w, left, right, y, bottom+1, threshold)) bottom++;
        if (bottom-top < 5) return null;
        int guard = Math.round((right-left)*0.035f);
        return new Rect(Math.max(0, left-guard), top, Math.min(w, right+guard+1), bottom+1);
    }

    private static boolean sameStripeRow(byte[] gray, int w, int left, int right, int base, int y, int threshold) {
        int different = 0;
        for (int x = left; x <= right; x++)
            if (((gray[base*w+x] & 255) < threshold) != ((gray[y*w+x] & 255) < threshold)) different++;
        return different < (right-left+1)*0.10;
    }

    static com.google.zxing.Result readBarcode(byte[] gray, int w, int h) {
        // A whole card may have a barcode close to the top or bottom and a separate marketing QR.
        // Inspect linear symbols across the image before falling back to the camera decoder.
        EnumMap<DecodeHintType,Object> hints = new EnumMap<>(DecodeHintType.class);
        EnumSet<BarcodeFormat> linear = EnumSet.copyOf(BarcodeImages.FORMATS);
        linear.remove(BarcodeFormat.QR_CODE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, linear);
        hints.put(DecodeHintType.TRY_HARDER, true);
        hints.put(DecodeHintType.ASSUME_GS1, true);
        hints.put(DecodeHintType.RETURN_CODABAR_START_END, true);
        PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(gray, w, h, 0, 0, w, h, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            com.google.zxing.Result code = new MultiFormatReader().decode(bitmap, hints);
            if (PreviewDecoder.canStore(code)) return code;
        } catch (NotFoundException missing) {
            // Retry other supported formats and rotated/low contrast rows below.
        }
        com.google.zxing.Result code = new PreviewDecoder(false).decode(gray, w, h);
        if (code != null && PreviewDecoder.canStore(code)) return code;
        try {
            code = PhotographedQr.read(bitmap.getBlackMatrix());
            if (code == null) code = PhotographedQr.read(new GlobalHistogramBinarizer(source).getBlackMatrix());
        } catch (NotFoundException noContrast) {
            return null;
        }
        return code != null && PreviewDecoder.canStore(code) ? code : null;
    }

    private static String recognizeText(Context context, Bitmap photo) throws IOException {
        File models = prepareModels(context);
        TessBaseAPI tess = new TessBaseAPI();
        try {
            if (!tess.init(models.getAbsolutePath(), "rus+eng")) throw new IOException("Недоступны языковые модели.");
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT);
            tess.setImage(photo);
            String text = tess.getUTF8Text();
            if (text == null || text.trim().isEmpty()) return "";
            ResultIterator lines = tess.getResultIterator();
            if (lines == null) return text.trim();
            int level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
            StringBuilder kept = new StringBuilder();
            boolean removed = false;
            try {
                lines.begin();
                do {
                    String line = lines.getUTF8Text(level);
                    if (line == null) continue;
                    if (isThinArtifact(line, lines.getBoundingBox(level), photo.getHeight(), lines.confidence(level))) {
                        removed = true;
                        continue;
                    }
                    kept.append(line);
                    if (!line.endsWith("\n")) kept.append('\n');
                } while (lines.next(level));
            } finally {
                lines.delete();
            }
            return removed ? kept.toString().trim() : text.trim();
        } finally {
            tess.recycle();
        }
    }

    // Narrow desk slivers after rectification, or a single remaining barcode edge, can be
    // interpreted as a full text line. Use its actual ink bounds, independent of word length.
    static boolean isThinArtifact(String line, int[] box, int imageHeight, float confidence) {
        if (box == null || box.length < 4 || confidence >= 60) return false;
        int height = box[3] - box[1], width = box[2] - box[0];
        if (height <= 0 || width < height * 8) return false;
        for (int i = 0; i < line.length(); i++) {
            if (Character.isDigit(line.charAt(i))) return false;
        }
        boolean atEdge = box[1] <= 1 || box[3] >= imageHeight - 1;
        return height <= 2 || (atEdge && height <= Math.max(2, imageHeight / 80));
    }

    private static synchronized File prepareModels(Context context) throws IOException {
        File root = new File(context.getNoBackupFilesDir(), "ocr-fast-4.1.0");
        File dir = new File(root, "tessdata");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Недостаточно места для языковых моделей.");
        installModel(context, dir, "rus.traineddata", 3861738);
        installModel(context, dir, "eng.traineddata", 4113088);
        return root;
    }

    private static void installModel(Context context, File dir, String name, long expectedBytes) throws IOException {
        File model = new File(dir, name);
        if (model.length() == expectedBytes) return;
        AtomicFile destination = new AtomicFile(model);
        try (InputStream input = context.getAssets().open("tessdata/" + name)) {
            FileOutputStream output = destination.startWrite();
            try {
                byte[] buffer = new byte[32768];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    total += count;
                }
                if (total != expectedBytes) throw new IOException("Не удалось распаковать языковую модель.");
                destination.finishWrite(output);
            } catch (IOException ex) {
                destination.failWrite(output);
                throw ex;
            }
        }
    }
}
