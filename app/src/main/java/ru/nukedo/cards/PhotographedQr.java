package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.DecodeHintType;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.ResultPoint;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.DecoderResult;
import com.google.zxing.common.DetectorResult;
import com.google.zxing.common.GridSampler;
import com.google.zxing.qrcode.decoder.Decoder;
import com.google.zxing.qrcode.detector.Detector;
import java.util.Collections;

/** Recover a QR whose three finder patterns are legible in a perspective-skewed photograph. */
final class PhotographedQr {
    private PhotographedQr() {}

    static Result read(BitMatrix image) {
        DetectorResult symbol;
        try {
            symbol = new Detector(image).detect(Collections.singletonMap(DecodeHintType.TRY_HARDER, true));
        } catch (ReaderException missingFinders) {
            return null;
        }
        Decoder decoder = new Decoder();
        ResultPoint[] finders = symbol.getPoints();
        try {
            return result(decoder.decode(symbol.getBits()), finders);
        } catch (ReaderException invalidGrid) {
            // Version 1 has no alignment pattern in the fourth corner. The detector
            // estimates that corner as a parallelogram, which is inaccurate at an angle.
        }
        int size = symbol.getBits().getWidth();
        if (finders.length != 3 || size > 45) return null;
        ResultPoint bottomLeft = finders[0], topLeft = finders[1], topRight = finders[2];
        float side = size - 7;
        float ux = (topRight.getX() - topLeft.getX()) / side;
        float uy = (topRight.getY() - topLeft.getY()) / side;
        float vx = (bottomLeft.getX() - topLeft.getX()) / side;
        float vy = (bottomLeft.getY() - topLeft.getY()) / side;
        float fourthX = topRight.getX() + bottomLeft.getX() - topLeft.getX();
        float fourthY = topRight.getY() + bottomLeft.getY() - topLeft.getY();

        // Try small corrections first, always anchored to the observed finder centres.
        // The 120 candidates cover a +/-2.5-module displacement, independent of photo resolution.
        float anchor = 3.5f, far = size - anchor;
        for (int ring = 1; ring <= 5; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dy = -ring; dy <= ring; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != ring) continue;
                    float x = fourthX + (dx*ux + dy*vx) * .5f;
                    float y = fourthY + (dx*uy + dy*vy) * .5f;
                    try {
                        BitMatrix modules = GridSampler.getInstance().sampleGrid(image, size, size,
                                anchor, anchor, far, anchor, far, far, anchor, far,
                                topLeft.getX(), topLeft.getY(), topRight.getX(), topRight.getY(),
                                x, y, bottomLeft.getX(), bottomLeft.getY());
                        return result(decoder.decode(modules), finders);
                    } catch (ReaderException invalidGrid) {
                        // Only accept data after ZXing validates the QR format and error correction.
                    }
                }
            }
        }
        return null;
    }

    private static Result result(DecoderResult decoded, ResultPoint[] finders) {
        Result result = new Result(decoded.getText(), decoded.getRawBytes(), finders, BarcodeFormat.QR_CODE);
        result.putMetadata(ResultMetadataType.SYMBOLOGY_IDENTIFIER, "]Q" + decoded.getSymbologyModifier());
        if (decoded.hasStructuredAppend()) {
            result.putMetadata(ResultMetadataType.STRUCTURED_APPEND_SEQUENCE, decoded.getStructuredAppendSequenceNumber());
            result.putMetadata(ResultMetadataType.STRUCTURED_APPEND_PARITY, decoded.getStructuredAppendParity());
        }
        if (decoded.getByteSegments() != null)
            result.putMetadata(ResultMetadataType.BYTE_SEGMENTS, decoded.getByteSegments());
        result.putMetadata(ResultMetadataType.ERROR_CORRECTION_LEVEL, decoded.getECLevel());
        return result;
    }
}
