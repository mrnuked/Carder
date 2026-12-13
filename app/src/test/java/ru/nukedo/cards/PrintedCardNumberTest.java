package ru.nukedo.cards;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class PrintedCardNumberTest {
    @Test public void twoDimensionalCodesKeepPayloadSeparateFromEditableNumber() {
        for (String type : new String[]{"DATA_MATRIX","AZTEC","PDF_417"}) {
            assertTrue(PrintedCardNumber.isSeparate(type, "club|serial=000012345678|v=1"));
            assertFalse(PrintedCardNumber.isSeparate(type, "000012345678"));
            assertEquals("000012345678", PrintedCardNumber.confirmedSerial(type,"K000012345678","0000 1234 5679"));
        }
    }

    @Test public void qrSerialCanConfirmOneOcrDigitWithoutChangingItsEncodedPrefix() {
        String payload = "K0000012345678901";
        assertEquals("0000012345678901", PrintedCardNumber.confirmedSerial("QR_CODE",payload,"0000 9123 4567 8901"));
        assertEquals("", PrintedCardNumber.confirmedSerial("QR_CODE",payload,"7777000011112222"));
        assertEquals("", PrintedCardNumber.confirmedSerial("QR_CODE","https://example.test/0000012345678901","0000012345678901"));
        assertEquals("", PrintedCardNumber.confirmedSerial("CODE_128",payload,"0000012345678901"));
    }

    @Test public void extractsOneMembershipNumberAndPreservesLeadingZeros() {
        assertEquals("0000012345678901", PrintedCardNumber.from("Горячая линия\n8 800 123-45-67\nPIN: 0042\n0000 0123 4567 8901"));
        assertEquals("006481", PrintedCardNumber.from("Номер карты № 006481\n123456789012"));
        assertEquals("", PrintedCardNumber.from("PIN: 0042\n12/2029\n8 800 100-10-10"));
        assertEquals("", PrintedCardNumber.from("123456789012\n987654321098"));
    }

    @Test public void opaqueQrHasItsOwnPrintedNumberInBothTransferPaths() {
        Card raw = new Card("Club", "", "plain", "QR_CODE", "https://example.test/loyalty/abc?sig=007");
        Card c = new Card(raw.name, "", raw.style, raw.format, raw.value, "", "", "", "", "001234");
        assertTrue(PrintedCardNumber.isSeparate(raw.format, raw.value));
        assertFalse(PrintedCardNumber.isSeparate("QR_CODE","00589"));
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        for (String page : TransferCodec.encode(Arrays.asList(raw, c))) receiver.accept(page);
        assertEquals("", receiver.cards().get(0).printedNumber);
        assertTrue(c.sameRecord(receiver.cards().get(1)));
        Card restored = TransferCodec.fromJson(TransferCodec.toJson(Collections.singletonList(c))).get(0);
        assertEquals("001234", restored.printedNumber);
        assertEquals(raw.value, restored.value);
        assertTrue(raw.enrich(restored).sameRecord(c));
    }
}
