package ru.nukedo.cards;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;
import org.junit.Test;
import static org.junit.Assert.*;

public class BackRecognitionTest {
    @Test public void removesThinLowConfidenceArtifactsWithoutDroppingShortLabelsOrPins() {
        assertTrue(BackRecognition.isThinArtifact("ЕВЕ",new int[]{0,0,155,9},877,4));
        assertTrue(BackRecognition.isThinArtifact("_ _",new int[]{335,753,408,754},877,45));
        assertTrue(BackRecognition.isThinArtifact("ee",new int[]{2,875,262,877},877,44));
        assertFalse(BackRecognition.isThinArtifact("VIP",new int[]{5,0,38,12},877,30));
        assertFalse(BackRecognition.isThinArtifact("0042",new int[]{5,0,95,9},877,40));
        assertFalse(BackRecognition.isThinArtifact("PIN",new int[]{5,90,95,99},877,50));
        assertFalse(BackRecognition.isThinArtifact("АБ",new int[]{0,0,80,10},877,90));
    }
    @Test public void preservesLabelledDigitsAndRejectsUnrelatedNumbers() {
        assertEquals("0042", PrintedPin.from("Номер карты 1234567890123\nПИН-код карты: 0042"));
        assertEquals("001357", PrintedPin.from("PIN code\n001357"));
        assertEquals("", PrintedPin.from("Скидка 10%. Телефон 8 800 200 0700. Карта 0123456789012"));
        assertEquals("", PrintedPin.from("SPIN 1234\nПИН-КОД 46 00 01\nPIN 1234-7777"));
        assertEquals("", PrintedPin.from("ПИН 1234\nPIN 4321"));
    }

    @Test public void findsLinearPassAboveAdvertisingQrOnFullPhoto() throws Exception {
        int w=1000, h=620;
        byte[] photo = new byte[w*h];
        java.util.Arrays.fill(photo, (byte)255);
        stamp(photo, w, 50, 22, new MultiFormatWriter().encode("4601234567893", BarcodeFormat.EAN_13, 420, 55));
        stamp(photo, w, 710, 300, new MultiFormatWriter().encode("https://example.org/", BarcodeFormat.QR_CODE, 170, 170));
        com.google.zxing.Result result = BackRecognition.readBarcode(photo,w,h);
        assertNotNull(result);
        assertEquals(BarcodeFormat.EAN_13,result.getBarcodeFormat());
        assertEquals("4601234567893",result.getText());
    }

    @Test public void invertedVerticalBarcodeAtRightEdgeWinsOverStoreWebsite() throws Exception {
        checkInvertedBarcode(BarcodeImages.encode("CODE_128", "001234567890", 450, 64));
    }

    @Test public void invertedCodeWithNarrowMarginIsReadableOnGreyCard() throws Exception {
        checkInvertedBarcode(new MultiFormatWriter().encode("001234567890", BarcodeFormat.CODE_128, 450, 64));
    }

    private static void checkInvertedBarcode(BitMatrix barcode) throws Exception {
        int width = 1000, height = 620;
        byte[] photo = new byte[width * height];
        java.util.Arrays.fill(photo, (byte) 170);
        barcode.rotate90();
        barcode.flip();
        stamp(photo, width, 925, 45, barcode);
        stamp(photo, width, 100, 220, new MultiFormatWriter().encode("https://example.org/", BarcodeFormat.QR_CODE, 170, 170));
        com.google.zxing.Result result = BackRecognition.readBarcode(photo, width, height);
        assertNotNull(result);
        assertEquals(BarcodeFormat.CODE_128, result.getBarcodeFormat());
        assertEquals("001234567890", result.getText());
        for (com.google.zxing.ResultPoint point : result.getResultPoints()) {
            assertTrue(point.getX() >= 925 && point.getX() < 989);
        }
    }

    @Test public void readsSmallOffCentreMatrixSymbolsOnBothPaperColours() {
        int width = 1100, height = 715;
        String value = "001234567890";
        for (BarcodeFormat format : new BarcodeFormat[]{BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC,
                BarcodeFormat.PDF_417, BarcodeFormat.QR_CODE}) {
            BitMatrix symbol = BarcodeImages.encode(format.name(), value, format == BarcodeFormat.PDF_417 ? 540 : 143, 143);
            for (int i = 0; i < 2; i++) {
                byte[] photo = new byte[width * height];
                java.util.Arrays.fill(photo, (byte) (i == 0 ? 205 : 50));
                stamp(photo, width, width - symbol.getWidth() - 47, height - symbol.getHeight() - 38, symbol);
                com.google.zxing.Result result = BackRecognition.readBarcode(photo, width, height);
                assertNotNull(format.name() + " orientation " + i, result);
                assertEquals(format, result.getBarcodeFormat());
                assertEquals(value, result.getText());
                symbol.flip();
                symbol.rotate90();
            }
        }
    }

    @Test public void oneLineWithoutChecksumDoesNotBecomeACardNumber() throws Exception {
        byte[] photo = new byte[720 * 320];
        java.util.Arrays.fill(photo, (byte) 255);
        BitMatrix stripes = new MultiFormatWriter().encode("000193", BarcodeFormat.CODE_39, 460, 1);
        stamp(photo, 720, 55, 160, stripes);
        assertNull(BackRecognition.readBarcode(photo, 720, 320));
    }

    private static void stamp(byte[] image, int width, int left, int top, BitMatrix code) {
        for (int y=0;y<code.getHeight();y++)
            for (int x=0;x<code.getWidth();x++)
                image[(top+y)*width+left+x] = code.get(x,y) ? 0 : (byte)255;
    }
}
