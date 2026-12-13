package ru.nukedo.cards;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.pdf417.encoder.Compaction;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;

public final class BarcodeImages {
    static final Set<BarcodeFormat> LINEAR_FORMATS = Collections.unmodifiableSet(EnumSet.of(
            BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93,
            BarcodeFormat.ITF, BarcodeFormat.CODABAR));
    static final Set<BarcodeFormat> FORMATS;
    static {
        EnumSet<BarcodeFormat> all = EnumSet.copyOf(LINEAR_FORMATS);
        Collections.addAll(all, BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417);
        FORMATS = Collections.unmodifiableSet(all);
    }
    private static final String CODE_39_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%";

    private BarcodeImages() {}

    static boolean isSquare(String format) {
        return "QR_CODE".equals(format) || "DATA_MATRIX".equals(format) || "AZTEC".equals(format);
    }

    static boolean isMatrix(String format) {
        return isSquare(format) || "PDF_417".equals(format);
    }

    static boolean isText(String value) {
        if (value == null || value.isEmpty() || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\ufffd' || (Character.isISOControl(c) && c != '\t' && c != '\r' && c != '\n')) return false;
        }
        return true;
    }

    public static boolean supports(String format) {
        try {
            return format != null && FORMATS.contains(BarcodeFormat.valueOf(format));
        } catch (IllegalArgumentException unknown) {
            return false;
        }
    }

    public static void validate(String format, String value) {
        encode(format, value, 1, 1);
    }

    public static boolean isValid(String format, String value) {
        try {
            validate(format, value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static BitMatrix encode(String name, String value, int width, int height) {
        if (!supports(name) || value == null || value.isEmpty() || value.length() > 4096) {
            throw new IllegalArgumentException("Недопустимый формат или пустой код");
        }
        BarcodeFormat format = BarcodeFormat.valueOf(name);
        switch (format) {
            case EAN_13:
            case EAN_8:
            case UPC_A:
            case UPC_E:
                int length = format == BarcodeFormat.EAN_13 ? 13 : format == BarcodeFormat.UPC_A ? 12 : 8;
                if (value.length() != length || !value.matches("[0-9]+")) {
                    throw new IllegalArgumentException("Введите все цифры, включая контрольную");
                }
                break;
            case CODE_39:
                for (int i = 0; i < value.length(); i++) {
                    if (CODE_39_ALPHABET.indexOf(value.charAt(i)) < 0) {
                        throw new IllegalArgumentException("Недопустимый символ Code 39");
                    }
                }
                break;
            case CODE_128:
            case CODE_93:
                if (!StandardCharsets.US_ASCII.newEncoder().canEncode(value)) {
                    throw new IllegalArgumentException("Недопустимый символ штрихкода");
                }
                break;
            case ITF:
                if (value.length() < 6 || value.length() % 2 != 0 || !value.matches("[0-9]+")) {
                    throw new IllegalArgumentException("ITF требует чётного числа цифр, минимум шесть");
                }
                break;
            case CODABAR:
                if (!value.matches("[A-D][0-9\\-\\$:/+.]{2,}[A-D]")) {
                    throw new IllegalArgumentException("Введите начальную и конечную буквы Codabar");
                }
                break;
            case QR_CODE:
                if (!StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
                    throw new IllegalArgumentException("Неверное текстовое значение QR");
                }
                break;
            case DATA_MATRIX:
            case AZTEC:
            case PDF_417:
                if (!isText(value)) throw new IllegalArgumentException("Код содержит нетекстовые данные");
                break;
            default:
                throw new IllegalArgumentException("Неподдерживаемый формат");
        }
        EnumMap<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        if (format == BarcodeFormat.QR_CODE) {
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 4);
        } else if (isMatrix(name)) {
            if (format != BarcodeFormat.DATA_MATRIX && !StandardCharsets.US_ASCII.newEncoder().canEncode(value)) {
                hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
                if (format == BarcodeFormat.PDF_417) hints.put(EncodeHintType.PDF417_COMPACTION, Compaction.BYTE);
            }
            hints.put(EncodeHintType.MARGIN, 0);
        } else {
            // For linear writers the margin is the combined quiet zone on BOTH sides.
            hints.put(EncodeHintType.MARGIN, 24);
        }
        try {
            MultiFormatWriter writer = new MultiFormatWriter();
            if (isMatrix(name) && format != BarcodeFormat.QR_CODE) {
                BitMatrix raw = format == BarcodeFormat.DATA_MATRIX
                        ? CardDataMatrix.encode(value) : writer.encode(value, format, 1, 1, hints);
                return fitWithBorder(raw, width, height);
            }
            return writer.encode(value, format, width, height, hints);
        } catch (WriterException | IndexOutOfBoundsException | IllegalStateException invalid) {
            throw new IllegalArgumentException("Значение не помещается в этот код", invalid);
        }
    }

    // Data Matrix and Aztec writers omit the quiet zone. PDF417 adds it outside the
    // requested size. Scale native modules by an integer and centre them inside the panel.
    private static BitMatrix fitWithBorder(BitMatrix raw, int width, int height) {
        int cols = raw.getWidth(), rows = raw.getHeight();
        int scale = Math.max(1, Math.min(width / (cols + 4), height / (rows + 4)));
        int w = Math.max(width, cols + 4), h = Math.max(height, rows + 4);
        int left = (w - cols * scale) / 2, top = (h - rows * scale) / 2;
        BitMatrix image = new BitMatrix(w, h);
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cols; x++) {
                if (raw.get(x, y)) image.setRegion(left + x * scale, top + y * scale, scale, scale);
            }
        }
        return image;
    }

    public static Bitmap render(String format, String value, int width, int height) {
        if (width <= 0 || height <= 0 || (long) width * height > 12_000_000L) {
            throw new IllegalArgumentException("Недопустимый размер изображения");
        }
        BitMatrix matrix = encode(format, value, width, height);
        int columns = matrix.getWidth();
        int rows = matrix.getHeight();
        Bitmap bitmap = Bitmap.createBitmap(columns, rows, Bitmap.Config.ARGB_8888);
        int[] line = new int[columns];
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < columns; x++) {
                line[x] = matrix.get(x, y) ? 0xff000000 : 0xffffffff;
            }
            bitmap.setPixels(line, 0, columns, 0, y, columns, 1);
        }
        return bitmap;
    }
}
