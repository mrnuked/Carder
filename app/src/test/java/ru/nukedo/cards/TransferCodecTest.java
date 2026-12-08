package ru.nukedo.cards;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.Result;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class TransferCodecTest {
    private Card pass(String label, String number) {
        return new Card(label, "Магазин", "leaf", "CODE_128", number);
    }

    private List<Card> collection() {
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            cards.add(pass("Зёрна 🍃 «Книги | кофе» " + i, "0000" + i));
        }
        return cards;
    }

    @Test public void oneQrForSmallWalletReproducesOriginalValuesAndCovers() throws Exception {
        Card first = pass("Лист", "000123");
        Card second = new Card("Зёрна 🍃", "Кофейня", "coffee", "QR_CODE", "привет|\\/世界");
        List<String> pages = TransferCodec.encode(Arrays.asList(first, second));
        assertEquals(1, pages.size());

        // Decode a real, UTF-8 QR image before handing it to the receiver.
        BitMatrix matrix = BarcodeImages.encode("QR_CODE", pages.get(0), 640, 640);
        int[] pixels = new int[640 * 640];
        for (int y = 0; y < 640; y++) {
            for (int x = 0; x < 640; x++) pixels[y * 640 + x] = matrix.get(x, y) ? 0xff000000 : 0xffffffff;
        }
        QRCodeReader reader = new QRCodeReader();
        Result decoded = reader.decode(new BinaryBitmap(new HybridBinarizer(
                new RGBLuminanceSource(640, 640, pixels))));
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        receiver.accept(decoded.getText());
        assertTrue(receiver.complete());
        assertEquals("000123", receiver.cards().get(0).value);
        Card imported = receiver.cards().get(1);
        assertEquals(second.name, imported.name);
        assertEquals(second.category, imported.category);
        assertEquals(second.style, imported.style);
        assertEquals(second.format, imported.format);
        assertEquals(second.value, imported.value);
    }

    @Test public void acceptsShuffledPartsAndDoesNotDoubleCountDuplicateScans() {
        List<Card> source = collection();
        List<String> pages = TransferCodec.encode(source);
        assertTrue(pages.size() > 1);
        Collections.reverse(pages);
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        for (int i = 0; i < pages.size(); i++) {
            receiver.accept(pages.get(i));
            receiver.accept(pages.get(i));
            assertEquals(i + 1, receiver.received());
            assertEquals(pages.size(), receiver.total());
            if (i + 1 < pages.size()) assertThrows(IllegalArgumentException.class, receiver::cards);
        }
        assertEquals(source.size(), receiver.cards().size());
        for (int i = 0; i < source.size(); i++) {
            assertEquals(source.get(i).name, receiver.cards().get(i).name);
            assertEquals(source.get(i).value, receiver.cards().get(i).value);
        }
    }

    @Test public void wrongCollectionOrConflictingDuplicatePreservesAlreadyScannedParts() {
        List<String> pages = TransferCodec.encode(collection());
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        receiver.accept(pages.get(0));
        String other = TransferCodec.encode(Collections.singletonList(pass("Другой", "1234"))).get(0);
        assertThrows(IllegalArgumentException.class, () -> receiver.accept(other));
        String first = pages.get(0);
        String corrupted = first.substring(0, first.length() - 2) + "XX";
        assertThrows(IllegalArgumentException.class, () -> receiver.accept(corrupted));
        assertEquals(1, receiver.received());
        for (String page : pages) receiver.accept(page);
        assertTrue(receiver.complete());
    }

    @Test public void corruptedCompleteSetCreatesNoCardsAndCanBeRescanned() {
        List<String> pages = TransferCodec.encode(collection());
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        for (int i = 0; i < pages.size() - 1; i++) receiver.accept(pages.get(i));
        String last = pages.get(pages.size() - 1);
        assertThrows(IllegalArgumentException.class,
                () -> receiver.accept(last.substring(0, last.length() - 1) + "!"));
        assertEquals(0, receiver.received());
        assertFalse(receiver.complete());
        for (String page : pages) receiver.accept(page);
        assertTrue(receiver.complete());
    }

    @Test public void mergingIsIdempotentAndPreservesExistingAppearance() {
        Card existing = pass("Лист", "000123");
        Card renamed = new Card("Другой вид", "", "book", "CODE_128", "000123");
        Card differentFormat = new Card("QR", "", "book", "QR_CODE", "000123");
        List<Card> additions = WalletStore.newCards(Collections.singletonList(existing),
                Arrays.asList(renamed, differentFormat, differentFormat));
        assertEquals(1, additions.size());
        assertSame(differentFormat, additions.get(0));
        assertTrue(WalletStore.newCards(Arrays.asList(existing, differentFormat), additions).isEmpty());
    }

    @Test public void rejectsInvalidArchiveAndUnsupportedOrInvalidStoreBarcode() {
        assertThrows(IllegalArgumentException.class, () -> TransferCodec.fromJson("{\"v\":3,\"cards\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> TransferCodec.fromJson(
                "{\"v\":1,\"cards\":[[\"Лист\",\"\",\"leaf\",\"QR_CODE\",\"a\"],"
                        + "[\"X\",\"\",\"leaf\",\"EAN_13\",\"4601234567894\"]]}"));
        assertThrows(IllegalArgumentException.class, () -> TransferCodec.fromJson(
                "{\"v\":1,\"cards\":[[\"X\",\"\",\"leaf\",\"UNKNOWN\",\"1\"]]}"));
        assertThrows(IllegalArgumentException.class, () -> TransferCodec.fromJson(
                "{\"v\":1,\"cards\":[]} extra"));
    }
}
