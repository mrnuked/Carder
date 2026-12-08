package ru.nukedo.cards;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

public class PhotoTransferTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private Card card(String pin, String text, String front, String back) {
        return new Card("Магазин", "Спорт", "plain", "CODE_128", "000045", pin, text, front, back);
    }

    @Test public void oldWalletAndQrRemainReadable() {
        String old = "{\"v\":1,\"cards\":[[\"Кофе\",\"\",\"coffee\",\"CODE_128\",\"00099\"]]}";
        Card c = TransferCodec.fromJson(old).get(0);
        assertEquals("",c.frontPhoto);
        assertEquals("",c.pin);
        assertTrue(TransferCodec.encode(Collections.singletonList(c)).get(0).startsWith("CARDS1|"));
        assertEquals("00099",c.value);
    }

    @Test public void qrPreservesPinOcrAndOmitsImageReferences() {
        String ref = String.join("",Collections.nCopies(64,"a"));
        Card c = card("0382","Номер клуба\nПОКУПАТЕЛЬ | 🎫",ref,ref);
        List<String> pages = TransferCodec.encode(Collections.singletonList(c));
        TransferCodec.Collector receiver = new TransferCodec.Collector();
        for (String page : pages) { assertTrue(page.startsWith("CARDS2|")); receiver.accept(page); }
        Card copy = receiver.cards().get(0);
        assertEquals("0382",copy.pin);
        assertEquals(c.backText,copy.backText);
        assertEquals("",copy.frontPhoto);
        assertEquals("",copy.backPhoto);
        WalletStore.Merge plan = WalletStore.merge(Collections.singletonList(copy),Arrays.asList(c,c));
        assertEquals(0,plan.added);
        assertEquals(1,plan.enriched);
        assertTrue(plan.cards.get(0).sameRecord(c));
        assertEquals(0,WalletStore.merge(plan.cards,Collections.singletonList(c)).enriched);
    }

    @Test public void editsAndPhotosRemainIntactWhenDuplicateIsEnriched() {
        String a = String.join("",Collections.nCopies(64,"a"));
        String b = String.join("",Collections.nCopies(64,"b"));
        Card original = new Card("Моя подпись","","book","CODE_128","000045","001","",a,"");
        Card imported = card("002","Текст",b,b);
        Card merged = WalletStore.merge(Collections.singletonList(original),Collections.singletonList(imported)).cards.get(0);
        assertEquals("Моя подпись",merged.name);
        assertEquals("001",merged.pin);
        assertEquals("Текст",merged.backText);
        assertEquals(a,merged.frontPhoto);
        assertEquals(b,merged.backPhoto);
    }

    @Test public void photoOnlyIdentityIsValidatedAndSurvivesTransfer() {
        String ref = String.join("",Collections.nCopies(64,"c"));
        Card c = new Card("Клуб","","plain","PHOTO",ref,"","","",ref);
        TransferCodec.Collector collector = new TransferCodec.Collector();
        for (String qr : TransferCodec.encode(Collections.singletonList(c))) collector.accept(qr);
        assertEquals(ref,collector.cards().get(0).value);
        assertEquals("",collector.cards().get(0).backPhoto);
        assertThrows(IllegalArgumentException.class, () -> new Card("X","","plain","PHOTO","123","","","",""));
    }

    @Test public void fullBackupStoresIdenticalPhotoOnceAndRestoresExactBytes() throws Exception {
        File photos = tmp.newFolder("images");
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (InputStream input = getClass().getResourceAsStream("/backup-sample.jpg")) {
            assertNotNull(input);
            CardArchive.copy(input,data,CardPhotos.MAX_BYTES);
        }
        byte[] source = data.toByteArray();
        String ref = CardPhotos.copyPhoto(new ByteArrayInputStream(source),new ByteArrayOutputStream());
        Files.write(new File(photos,ref+".jpg").toPath(),source);
        Card c = card("0012","Карта клуба",ref,ref);
        File zip = tmp.newFile();
        try (FileOutputStream out = new FileOutputStream(zip)) { CardArchive.write(Collections.singletonList(c),photos,out); }
        try (ZipFile contents = new ZipFile(zip)) { assertEquals(2,contents.size()); }
        try (CardArchive backup = new CardArchive(zip)) {
            assertTrue(c.sameRecord(backup.cards.get(0)));
            int[] copies = {0};
            backup.readPhotos(tmp.getRoot(),(hash,jpeg) -> {
                copies[0]++;
                assertEquals(ref,hash);
                assertArrayEquals(source,Files.readAllBytes(jpeg.toPath()));
            });
            assertEquals(1,copies[0]);
        }
    }

    @Test public void incompleteOrDamagedArchiveCannotBeImported() throws Exception {
        String ref = String.join("",Collections.nCopies(64,"e"));
        Card c = card("","",ref,"");
        String manifest = TransferCodec.toJson(Collections.singletonList(c));
        assertThrows(IOException.class, () -> new CardArchive(archive(manifest,null)));
        assertThrows(IOException.class, () -> new CardArchive(archive(manifest,"../photos/x")));
        try (CardArchive damaged = new CardArchive(archive(manifest,"photos/"+ref+".jpg"))) {
            assertThrows(IOException.class, () -> damaged.readPhotos(tmp.getRoot(), (hash,jpeg) -> fail()));
        }
        assertThrows(IllegalArgumentException.class, () -> card("","","../x",""));
    }
    private File archive(String json,String photoPath) throws IOException {
        File file = tmp.newFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            out.putNextEntry(new ZipEntry("wallet.json"));
            out.write(json.getBytes(StandardCharsets.UTF_8)); out.closeEntry();
            if (photoPath != null) {
                out.putNextEntry(new ZipEntry(photoPath)); out.write(2); out.closeEntry();
            }
        }
        return file;
    }
}
