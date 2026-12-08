package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;

import org.junit.Test;
import java.io.InputStream;
import static org.junit.Assert.*;

public class BarcodeRoundTripTest {
    private static byte[] luma(BitMatrix image, boolean rotate) {
        int w = image.getWidth(), h = image.getHeight();
        byte[] pixels = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int offset = rotate ? x * h + h - 1 - y : y * w + x;
                pixels[offset] = image.get(x, y) ? 0 : (byte) 255;
            }
        }
        return pixels;
    }

    @Test public void cashierSymbolsDecodeWithTheCameraPipelineInBothOrientations() {
        String[][] samples = {{"EAN_13", "4601234567893"}, {"EAN_8", "96385074"},
                {"UPC_A", "036000291452"}, {"UPC_E", "04252614"}, {"CODE_128", "000123a-7"},
                {"CODE_39", "00012-X"}, {"CODE_93", "a0019"}, {"ITF", "00123456"},
                {"CODABAR", "C001234D"}, {"QR_CODE", "Карта 00017 / café 🌿"}};
        PreviewDecoder decoder = new PreviewDecoder(false);
        for (String[] sample : samples) {
            boolean square = "QR_CODE".equals(sample[0]);
            BitMatrix image = BarcodeImages.encode(sample[0], sample[1], 800, square ? 800 : 180);
            for (boolean rotate : new boolean[]{false, true}) {
                Result result = decoder.decode(luma(image, rotate),
                        rotate ? image.getHeight() : image.getWidth(),
                        rotate ? image.getWidth() : image.getHeight());
                assertNotNull(sample[0], result);
                assertEquals(sample[0], result.getBarcodeFormat().name());
                assertEquals(sample[1], result.getText());
                assertTrue(sample[0], PreviewDecoder.canStore(result));
            }
        }
    }

    @Test public void transferReaderOnlyAcceptsQrAndPreservesPayload() {
        PreviewDecoder decoder = new PreviewDecoder(true);
        BitMatrix linear = BarcodeImages.encode("EAN_13", "4601234567893", 800, 180);
        assertNull(decoder.decode(luma(linear, false), 800, 180));
        String payload = "CARDS1:0a1b:1:1:A00000";
        BitMatrix code = BarcodeImages.encode("QR_CODE", payload, 440, 440);
        Result result = decoder.decode(luma(code, false), 440, 440);
        assertEquals(BarcodeFormat.QR_CODE, result.getBarcodeFormat());
        assertEquals(payload, result.getText());
    }

    @Test public void invalidOrSilentlyNormalizedValuesAreRejected() {
        assertFalse(BarcodeImages.isValid("EAN_13", "460123456789"));
        assertFalse(BarcodeImages.isValid("EAN_13", "4601234567894"));
        assertFalse(BarcodeImages.isValid("CODE_39", "lowercase"));
        assertFalse(BarcodeImages.isValid("CODABAR", "12345"));
        assertFalse(BarcodeImages.isValid("ITF", "12345"));
        assertFalse(BarcodeImages.isValid("CODE_128", "кириллица"));
        assertFalse(BarcodeImages.isValid("RSS_14", "00000000000001"));
        assertFalse(BarcodeImages.isValid(null, "123"));
    }

    @Test public void resampledBarEdgesFromTheVirtualCameraRemainReadable() throws Exception {
        // A luminance line from a virtual camera pointed at our independently encoded EAN-13.
        try (InputStream sample = getClass().getResourceAsStream("/camera-ean13-row.gray")) {
            assertNotNull(sample);
            byte[] row = sample.readAllBytes();
            int height = 120;
            byte[] frame = new byte[row.length * height];
            for (int y = 0; y < height; y++) System.arraycopy(row, 0, frame, y * row.length, row.length);
            Result decoded = new PreviewDecoder(false).decode(frame, row.length, height);
            assertNotNull(decoded);
            assertEquals("4601234567893", decoded.getText());
            assertEquals(BarcodeFormat.EAN_13, decoded.getBarcodeFormat());
        }
    }
}
