package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.ResultPoint;
import com.google.zxing.common.BitArray;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.common.detector.WhiteRectangleDetector;
import com.google.zxing.oned.MultiFormatOneDReader;

import java.util.EnumMap;
import java.util.EnumSet;

/** Search a whole card, including symbols far from the centre of the photograph. */
final class PhotographedCode {
    private PhotographedCode() {}

    static Result read(byte[] gray, int width, int height) {
        if (width < 16 || height < 16 || gray == null || gray.length < (long) width * height) return null;
        LuminanceSource source = new PlanarYUVLuminanceSource(gray, width, height, 0, 0, width, height, false);
        BinaryBitmap image = new BinaryBitmap(new HybridBinarizer(source));
        // A loyalty barcode can share the card with a QR for the store's website.
        Result result = readStripes(gray, image);
        if (result != null) return result;
        result = readMatrix(source, image);
        if (result != null) return result;
        LuminanceSource negative = source.invert();
        return readMatrix(negative, new BinaryBitmap(new HybridBinarizer(negative)));
    }

    private static Result readStripes(byte[] gray, BinaryBitmap image) {
        EnumMap<DecodeHintType,Object> hints = PreviewDecoder.hintsFor(BarcodeImages.LINEAR_FORMATS);
        MultiFormatOneDReader reader = new MultiFormatOneDReader(hints);
        int width = image.getWidth(), height = image.getHeight();
        for (boolean vertical : new boolean[]{false, true}) {
            int length = vertical ? height : width;
            int lines = vertical ? width : height;
            // ZXing sharpens a luminance row before decoding. Fill a single reusable
            // column buffer to do the same for vertical codes without rotating the JPEG.
            byte[] column = new byte[height];
            GlobalHistogramBinarizer columns = new GlobalHistogramBinarizer(
                    new PlanarYUVLuminanceSource(column, height, 1, 0, 0, height, 1, false));
            BitArray line = new BitArray(length);
            BitArray mask = new BitArray(length);
            mask.setRange(0, length);
            Result previous = null;
            int step = Math.max(1, lines / (vertical ? 96 : 256));
            for (int i = 0; i < lines; i++) {
                int pos = lines / 2 + ((i + 1) / 2) * step * (i % 2 == 0 ? 1 : -1);
                if (pos < 0 || pos >= lines) break;
                Result code = null;
                try {
                    if (vertical) {
                        for (int y = 0; y < height; y++) column[y] = gray[y * width + pos];
                        line = columns.getBlackRow(0, line);
                    } else line = image.getBlackRow(pos, line);
                    code = decodeLine(reader, hints, line, mask, pos, vertical);
                } catch (NotFoundException noContrast) {
                    // A low-contrast or resampled stripe can survive adaptive thresholding.
                }
                if (code == null && (vertical || i % 3 == 0)) {
                    try {
                        BitMatrix pixels = image.getBlackMatrix();
                        if (vertical) {
                            line.clear();
                            for (int y = 0; y < height; y++) if (pixels.get(pos, y)) line.set(y);
                        } else line = pixels.getRow(pos, line);
                        code = decodeLine(reader, hints, line, mask, pos, vertical);
                    } catch (NotFoundException noContrast) {
                        continue;
                    }
                }
                if (code == null && i % 5 == 0) {
                    code = readPanel(reader, hints, line, mask, pos, vertical, vertical ? column : gray);
                }
                if (code == null) continue;
                BarcodeFormat format = code.getBarcodeFormat();
                // These formats lack a mandatory checksum. Never infer one
                // from a single chance match in text or a patterned logo.
                if (format == BarcodeFormat.ITF || format == BarcodeFormat.CODABAR || format == BarcodeFormat.CODE_39) {
                    boolean confirmed = previous != null && previous.getBarcodeFormat() == format
                            && previous.getText().equals(code.getText());
                    previous = code;
                    if (!confirmed) continue;
                }
                if (PreviewDecoder.canStore(code)) return code;
            }
        }
        return null;
    }

    // On a pale or grey card the edge of a dark printed panel can appear as an
    // extra bar. Separate the brightest ink from both backgrounds without
    // changing stripe widths or guessing the missing quiet zone.
    private static Result readPanel(MultiFormatOneDReader reader, EnumMap<DecodeHintType,Object> hints,
                                    BitArray line, BitArray mask, int pos, boolean vertical, byte[] samples) {
        int length = line.getSize();
        int start = vertical ? 0 : length * pos;
        int low = 255, high = 0;
        for (int x = 0; x < length; x++) {
            int value = samples[start + x] & 255;
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        if (high - low < 64) return null;
        int bright = high - (high - low) / 4;
        line.clear();
        for (int x = 0; x < length; x++) {
            if ((samples[start + x] & 255) > bright) line.set(x);
        }
        return decodeLine(reader, hints, line, mask, pos, vertical);
    }

    private static Result decodeLine(MultiFormatOneDReader reader, EnumMap<DecodeHintType,Object> hints,
                                     BitArray line, BitArray mask, int pos, boolean vertical) {
        int length = line.getSize();
        if (line.isRange(0, length, false) || line.isRange(0, length, true)) return null;
        for (int polarity = 0; polarity < 2; polarity++) {
            if (polarity == 1) line.xor(mask);
            for (int direction = 0; direction < 2; direction++) {
                try {
                    Result result = reader.decodeRow(pos, line, hints);
                    ResultPoint[] points = result.getResultPoints();
                    for (int i = 0; points != null && i < points.length; i++) {
                        float x = points[i].getX();
                        if (direction == 1) x = length - 1 - x;
                        points[i] = vertical ? new ResultPoint(pos, x) : new ResultPoint(x, pos);
                    }
                    return result;
                } catch (NotFoundException missing) {
                    line.reverse();
                }
            }
        }
        return null;
    }

    private static Result readMatrix(LuminanceSource source, BinaryBitmap image) {
        try {
            BitMatrix pixels = image.getBlackMatrix();
            Result code = PhotographedQr.read(pixels);
            if (PreviewDecoder.canStore(code)) return code;
            MultiFormatReader reader = new MultiFormatReader();
            EnumMap<DecodeHintType,Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, EnumSet.of(BarcodeFormat.DATA_MATRIX,
                    BarcodeFormat.AZTEC, BarcodeFormat.PDF_417));
            reader.setHints(hints);
            code = decode(reader, image);
            if (code != null) return code;
            // Data Matrix and Aztec detectors start at the middle of their input.
            // Centre them on isolated printed regions instead of the entire card.
            hints.put(DecodeHintType.POSSIBLE_FORMATS, EnumSet.of(BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC));
            reader.setHints(hints);
            code = readIsolatedSymbols(image, pixels, reader);
            if (code != null) return code;
            code = PhotographedQr.read(new GlobalHistogramBinarizer(source).getBlackMatrix());
            return PreviewDecoder.canStore(code) ? code : null;
        } catch (NotFoundException noContrast) {
            return null;
        }
    }

    private static Result decode(MultiFormatReader reader, BinaryBitmap image) {
        try {
            Result code = reader.decodeWithState(image);
            return PreviewDecoder.canStore(code) ? code : null;
        } catch (NotFoundException missing) {
            return null;
        } finally {
            reader.reset();
        }
    }

    private static Result readIsolatedSymbols(BinaryBitmap image, BitMatrix pixels, MultiFormatReader reader) {
        int width = image.getWidth(), height = image.getHeight();
        int step = Math.max(12, Math.max(width, height) / 48);
        int attempts = 0;
        for (int y = step / 2; y < height; y += step) {
            for (int x = step / 2; x < width; x += step) {
                int horizontal = 0, vertical = 0;
                for (int i = Math.max(1, x - step); i < Math.min(width, x + step); i++)
                    if (pixels.get(i - 1, y) != pixels.get(i, y)) horizontal++;
                for (int i = Math.max(1, y - step); i < Math.min(height, y + step); i++)
                    if (pixels.get(x, i - 1) != pixels.get(x, i)) vertical++;
                if (horizontal < 2 || vertical < 2) continue;
                ResultPoint[] corners;
                try {
                    corners = new WhiteRectangleDetector(pixels, 10, x, y).detect();
                } catch (NotFoundException noBorder) {
                    continue;
                }
                int left = width, top = height, right = 0, bottom = 0;
                for (ResultPoint point : corners) {
                    left = Math.min(left, (int) point.getX());
                    right = Math.max(right, (int) point.getX());
                    top = Math.min(top, (int) point.getY());
                    bottom = Math.max(bottom, (int) point.getY());
                }
                int small = Math.min(right - left, bottom - top), large = Math.max(right - left, bottom - top);
                if (small < 18 || large > small * 4 || large > Math.min(width, height)) continue;
                int pad = Math.max(5, small / 10);
                left = Math.max(0, left - pad);
                top = Math.max(0, top - pad);
                right = Math.min(width, right + pad + 1);
                bottom = Math.min(height, bottom + pad + 1);
                Result code = decode(reader, image.crop(left, top, right - left, bottom - top));
                if (code != null) return code;
                if (++attempts >= 12) return null;
                x = Math.max(x, right - step / 2);
            }
        }
        return null;
    }
}
