package ru.nukedo.cards;

import com.google.zxing.common.BitMatrix;
import com.google.zxing.datamatrix.encoder.DefaultPlacement;
import com.google.zxing.datamatrix.encoder.ErrorCorrection;
import com.google.zxing.datamatrix.encoder.HighLevelEncoder;
import com.google.zxing.datamatrix.encoder.SymbolInfo;
import com.google.zxing.datamatrix.encoder.SymbolShapeHint;

import java.nio.charset.StandardCharsets;

/** Data Matrix ECC 200. Preserve the compact digit pairs used by loyalty card numbers. */
final class CardDataMatrix {
    private CardDataMatrix() {}

    static BitMatrix encode(String value) {
        String data = StandardCharsets.US_ASCII.newEncoder().canEncode(value)
                ? HighLevelEncoder.encodeHighLevel(value, SymbolShapeHint.FORCE_SQUARE, null, null)
                : utf8Segment(value);
        SymbolInfo info = SymbolInfo.lookup(data.length(), SymbolShapeHint.FORCE_SQUARE);
        String protectedData = ErrorCorrection.encodeECC200(data, info);
        if (info.getSymbolWidth() == 144) {
            // This size alone has two shorter blocks. Its parity groups start with
            // blocks 8, 9, 0, ..., 7, whereas ZXing 3.5 writes them in natural order.
            StringBuilder interleaved = new StringBuilder(data);
            for (int i = data.length(); i < protectedData.length(); i += 10) {
                interleaved.append(protectedData, i + 8, i + 10).append(protectedData, i, i + 8);
            }
            protectedData = interleaved.toString();
        }
        DefaultPlacement placement = new DefaultPlacement(protectedData, info.getSymbolDataWidth(), info.getSymbolDataHeight());
        placement.place();
        return drawRegions(info, placement);
    }

    // The bundled compact encoder can lose surrogate pairs or append digits to mixed-script text.
    private static String utf8Segment(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        int lengthBytes = bytes.length <= 249 ? 1 : 2;
        SymbolInfo info = SymbolInfo.lookup(3 + lengthBytes + bytes.length, SymbolShapeHint.FORCE_SQUARE);
        StringBuilder data = new StringBuilder(info.getDataCapacity());
        data.append((char)241).append((char)27).append((char)231); // ECI 26 (UTF-8), Base 256
        if (lengthBytes == 2) appendByte(data, 249 + bytes.length / 250);
        appendByte(data, bytes.length % 250);
        for (byte b : bytes) appendByte(data, b & 255);
        if (data.length() < info.getDataCapacity()) data.append((char)129);
        while (data.length() < info.getDataCapacity()) {
            int pad = 129 + 1 + (149 * (data.length() + 1)) % 253;
            data.append((char)(pad > 254 ? pad - 254 : pad));
        }
        return data.toString();
    }

    private static void appendByte(StringBuilder data, int value) {
        int offset = 1 + (149 * (data.length() + 1)) % 255;
        data.append((char)((value + offset) & 255));
    }

    private static BitMatrix drawRegions(SymbolInfo info, DefaultPlacement data) {
        BitMatrix symbol = new BitMatrix(info.getSymbolWidth(), info.getSymbolHeight());
        int w = info.matrixWidth, h = info.matrixHeight;
        for (int top = 0; top < symbol.getHeight(); top += h + 2) {
            for (int left = 0; left < symbol.getWidth(); left += w + 2) {
                // Each region has solid left and bottom edges plus alternating top and right edges.
                symbol.setRegion(left, top, 1, h + 2);
                symbol.setRegion(left, top + h + 1, w + 2, 1);
                for (int x = 0; x < w + 2; x += 2) symbol.set(left + x, top);
                for (int y = 1; y <= h; y += 2) symbol.set(left + w + 1, top + y);
                int startX = left / (w + 2) * w, startY = top / (h + 2) * h;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        if (data.getBit(startX + x, startY + y)) symbol.set(left + 1 + x, top + 1 + y);
                    }
                }
            }
        }
        return symbol;
    }
}
