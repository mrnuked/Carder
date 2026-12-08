package ru.nukedo.cards;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;

public final class BarcodeImages {
    static final Set<BarcodeFormat> FORMATS = Collections.unmodifiableSet(EnumSet.of(
            BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93,
            BarcodeFormat.ITF, BarcodeFormat.CODABAR, BarcodeFormat.QR_CODE));
    private static final String CODE_39_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%";

    private BarcodeImages() {}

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
            default:
                throw new IllegalArgumentException("Неподдерживаемый формат");
        }
        EnumMap<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        if (format == BarcodeFormat.QR_CODE) {
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 4);
        } else {
            // For linear writers the margin is the combined quiet zone on BOTH sides.
            hints.put(EncodeHintType.MARGIN, 24);
        }
        try {
            return new MultiFormatWriter().encode(value, format, width, height, hints);
        } catch (WriterException | IndexOutOfBoundsException invalid) {
            throw new IllegalArgumentException("Значение не помещается в этот код", invalid);
        }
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
