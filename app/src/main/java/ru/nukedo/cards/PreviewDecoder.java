package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.BitArray;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.oned.MultiFormatOneDReader;
import com.google.zxing.pdf417.PDF417ResultMetadata;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

final class PreviewDecoder {
    private final MultiFormatReader reader = new MultiFormatReader();
    private final MultiFormatOneDReader linear;
    private final EnumMap<DecodeHintType, Object> hints;
    private byte[] rotated = new byte[0];

    PreviewDecoder(boolean qrOnly) {
        hints = hintsFor(qrOnly ? Collections.singleton(BarcodeFormat.QR_CODE) : BarcodeImages.FORMATS);
        reader.setHints(hints);
        linear = qrOnly ? null : new MultiFormatOneDReader(hints);
    }

    static EnumMap<DecodeHintType, Object> hintsFor(Set<BarcodeFormat> formats) {
        EnumMap<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, formats);
        hints.put(DecodeHintType.RETURN_CODABAR_START_END, true);
        hints.put(DecodeHintType.ASSUME_GS1, true);
        int[] itfLengths = new int[38];
        for (int i = 0; i < itfLengths.length; i++) itfLengths[i] = 6 + 2 * i;
        hints.put(DecodeHintType.ALLOWED_LENGTHS, itfLengths);
        return hints;
    }

    Result decode(byte[] data, int width, int height) {
        if (data == null || width <= 0 || height <= 0 || data.length < (long) width * height) return null;
        Result result = read(data, width, height);
        if (result != null) return result;
        // A phone in portrait commonly receives landscape NV21 buffers with vertical barcodes.
        if (rotated.length != width * height) rotated = new byte[width * height];
        for (int x = 0; x < width; x++) {
            int destination = x * height;
            for (int y = height - 1; y >= 0; y--) rotated[destination++] = data[y * width + x];
        }
        return read(rotated, height, width);
    }

    private Result read(byte[] data, int width, int height) {
        PlanarYUVLuminanceSource luminance = new PlanarYUVLuminanceSource(
                data, width, height, 0, 0, width, height, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(luminance));
        try {
            return reader.decodeWithState(bitmap);
        } catch (NotFoundException missing) {
            return linear == null ? null : readLocalContrast(bitmap);
        } finally {
            reader.reset();
        }
    }

    // Some camera drivers resample narrow stripes. The default sharpened row can then
    // acquire false transitions. Retry the centre region with ZXing's 2D local threshold.
    private Result readLocalContrast(BinaryBitmap bitmap) {
        try {
            BitMatrix matrix = bitmap.getBlackMatrix();
            BitArray row = new BitArray(matrix.getWidth());
            int step = Math.max(1, matrix.getHeight() / 32);
            for (int i = 0; i < 15; i++) {
                int offset = ((i + 1) / 2) * step * (i % 2 == 0 ? 1 : -1);
                int y = matrix.getHeight() / 2 + offset;
                if (y < 0 || y >= matrix.getHeight()) continue;
                row = matrix.getRow(y, row);
                for (int direction = 0; direction < 2; direction++) {
                    try {
                        return linear.decodeRow(y, row, hints);
                    } catch (NotFoundException missing) {
                        row.reverse();
                    }
                }
            }
        } catch (NotFoundException noContrast) {
            return null;
        } finally {
            linear.reset();
        }
        return null;
    }

    static boolean canStore(Result result) {
        if (result == null || result.getBarcodeFormat() == null) return false;
        if (BarcodeImages.isMatrix(result.getBarcodeFormat().name()) && !BarcodeImages.isText(result.getText())) return false;
        Map<ResultMetadataType, Object> meta = result.getResultMetadata();
        if (meta != null) {
            String id = String.valueOf(meta.get(ResultMetadataType.SYMBOLOGY_IDENTIFIER));
            // A text-only card cannot reconstruct a GS1/structured-append symbol or an EAN add-on.
            if ("]C1".equals(id) || "]C2".equals(id) || id.matches("]Q[3456]") || id.matches("]d[2356]")
                    || meta.containsKey(ResultMetadataType.STRUCTURED_APPEND_SEQUENCE)
                    || meta.containsKey(ResultMetadataType.UPC_EAN_EXTENSION)) return false;
            Object pdf = meta.get(ResultMetadataType.PDF417_EXTRA_METADATA);
            if (pdf instanceof PDF417ResultMetadata && ((PDF417ResultMetadata)pdf).getFileId() != null) return false;
        }
        return BarcodeImages.isValid(result.getBarcodeFormat().name(), result.getText());
    }
}
