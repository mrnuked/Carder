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

    private static void stamp(byte[] image, int width, int left, int top, BitMatrix code) {
        for (int y=0;y<code.getHeight();y++)
            for (int x=0;x<code.getWidth();x++)
                image[(top+y)*width+left+x] = code.get(x,y) ? 0 : (byte)255;
    }
}
