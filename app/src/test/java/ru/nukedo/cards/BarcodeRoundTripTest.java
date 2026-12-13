package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.pdf417.PDF417ResultMetadata;

import org.junit.Test;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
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
                {"CODABAR", "C001234D"}, {"QR_CODE", "Карта 00017 / café 🌿"},
                {"DATA_MATRIX", "0008210050042"}, {"AZTEC", "0008210050042"}, {"PDF_417", "0008210050042"},
                {"DATA_MATRIX", "Карта №301 · café 🌿"}, {"AZTEC", "Карта №301 · café 🌿"},
                {"PDF_417", "Карта №301 · café 🌿"}};
        PreviewDecoder decoder = new PreviewDecoder(false);
        for (String[] sample : samples) {
            boolean square = BarcodeImages.isSquare(sample[0]);
            BitMatrix image = BarcodeImages.encode(sample[0], sample[1], 800, square ? 800 : 180);
            assertEquals(800, image.getWidth());
            assertEquals(square ? 800 : 180, image.getHeight());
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

    @Test public void utf8DataMatrixPreservesBothLengthEncodingsAndMultipleRegions() throws Exception {
        com.google.zxing.datamatrix.decoder.Decoder decoder = new com.google.zxing.datamatrix.decoder.Decoder();
        for (int size : new int[]{249, 250, 739, 1553}) {
            String payload = "Я" + "0".repeat(size - 2);
            assertEquals(payload, decoder.decode(CardDataMatrix.encode(payload)).getText());
        }
        String digits = "001200".repeat(500);
        assertEquals(digits, decoder.decode(CardDataMatrix.encode(digits)).getText());
        assertFalse(BarcodeImages.isValid("DATA_MATRIX", "Я".repeat(900)));
    }

    @Test public void twoDimensionalCardsKeepTheirFormatAndPayloadAcrossWalletAndQrTransfer() {
        List<Card> cards = new ArrayList<>();
        for (String format : new String[]{"DATA_MATRIX", "AZTEC", "PDF_417"}) {
            cards.add(new Card("Клуб", "", "plain", format, " 00042 | Тест ", "", "", "", "", "0042"));
        }
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        for (String page : TransferCodec.encode(cards)) receiver.accept(page);
        assertTrue(receiver.complete());
        List<Card> restored = TransferCodec.fromJson(TransferCodec.toJson(cards));
        for (int i = 0; i < cards.size(); i++) {
            assertTrue(cards.get(i).sameRecord(receiver.cards().get(i)));
            assertTrue(cards.get(i).sameRecord(restored.get(i)));
        }
    }

    @Test public void matrixCodesCannotBecomeQrTransfersOrSilentlyLoseSpecialData() {
        PreviewDecoder qrOnly = new PreviewDecoder(true);
        for (String format : new String[]{"DATA_MATRIX", "AZTEC", "PDF_417"}) {
            BitMatrix image = BarcodeImages.encode(format, "00042", 512, 512);
            assertNull(qrOnly.decode(luma(image, false), 512, 512));
            assertFalse(BarcodeImages.isValid(format, "0042\u0000\u001d"));
            assertFalse(BarcodeImages.isValid(format, "\ufffd"));
            assertFalse(BarcodeImages.isValid(format, "\ud800"));
        }
        Result gs1 = new Result("00042", null, null, BarcodeFormat.DATA_MATRIX);
        gs1.putMetadata(ResultMetadataType.SYMBOLOGY_IDENTIFIER, "]d2");
        assertFalse(PreviewDecoder.canStore(gs1));
        Result part = new Result("00042", null, null, BarcodeFormat.PDF_417);
        PDF417ResultMetadata meta = new PDF417ResultMetadata();
        meta.setFileId("1");
        part.putMetadata(ResultMetadataType.PDF417_EXTRA_METADATA, meta);
        assertFalse(PreviewDecoder.canStore(part));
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
