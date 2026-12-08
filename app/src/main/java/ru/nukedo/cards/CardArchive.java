package ru.nukedo.cards;

import android.content.Context;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Portable backup consisting of wallet.json and its unique, content-addressed JPEGs. */
final class CardArchive implements Closeable {
    static final long FILE_LIMIT = 1024L * 1024 * 1024;
    private static final String MANIFEST = "wallet.json";
    final List<Card> cards;
    private final ZipFile zip;
    private final Map<String, ZipEntry> images = new HashMap<>();

    CardArchive(File file) throws IOException {
        if (file.length() > FILE_LIMIT) throw new IOException("Файл больше 1 ГБ.");
        zip = new ZipFile(file);
        try {
            ZipEntry manifest = null;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            if (zip.size() > 4001) throw invalid();
            long total = 0;
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                long size = entry.getSize();
                if (size <= 0 || size > Math.max(TransferCodec.MAX_WALLET_BYTES, CardPhotos.MAX_BYTES)
                        || (total += size) > FILE_LIMIT || entry.isDirectory()) throw invalid();
                if (MANIFEST.equals(name)) {
                    if (manifest != null || size > TransferCodec.MAX_WALLET_BYTES) throw invalid();
                    manifest = entry;
                } else {
                    if (!name.matches("photos/[a-f0-9]{64}\\.jpg") || size > CardPhotos.MAX_BYTES) throw invalid();
                    String ref = name.substring(7, 71);
                    if (images.put(ref, entry) != null) throw invalid();
                }
            }
            if (manifest == null) throw invalid();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (CheckedInputStream in = checked(manifest)) {
                copy(in,body,TransferCodec.MAX_WALLET_BYTES);
                checkCrc(in,manifest);
            }
            // Report malformed UTF-8 rather than inserting replacement characters into a PIN or note.
            String json = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(body.toByteArray())).toString();
            cards = TransferCodec.fromJson(json);
            if (!refs(cards).equals(images.keySet())) throw new IOException("В архиве отсутствуют или добавлены лишние фотографии.");
        } catch (IOException | RuntimeException ex) {
            zip.close();
            throw ex;
        }
    }

    private static IOException invalid() { return new IOException("Некорректный архив карт."); }
    private CheckedInputStream checked(ZipEntry e) throws IOException {
        return new CheckedInputStream(zip.getInputStream(e), new CRC32());
    }
    private static void checkCrc(CheckedInputStream in, ZipEntry e) throws IOException {
        if (in.getChecksum().getValue() != e.getCrc()) throw invalid();
    }
    private static Set<String> refs(List<Card> cards) {
        Set<String> refs = new LinkedHashSet<>();
        for (Card c : cards) {
            if (!c.frontPhoto.isEmpty()) refs.add(c.frontPhoto);
            if (!c.backPhoto.isEmpty()) refs.add(c.backPhoto);
        }
        return refs;
    }

    static void copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[32768];
        long total = 0;
        int n;
        while ((n = input.read(buffer)) != -1) {
            if ((total += n) > limit) throw new IOException("Превышен допустимый размер файла.");
            output.write(buffer,0,n);
        }
    }

    static void write(List<Card> cards, File photoDir, OutputStream destination) throws IOException {
        byte[] body = TransferCodec.toJson(cards).getBytes(StandardCharsets.UTF_8);
        try (ZipOutputStream output = new ZipOutputStream(new BufferedOutputStream(destination))) {
            output.putNextEntry(new ZipEntry(MANIFEST));
            output.write(body);
            output.closeEntry();
            long size = body.length;
            for (String ref : refs(cards)) {
                File image = new File(photoDir, ref + ".jpg");
                if ((size += image.length()) > FILE_LIMIT - 1024 * 1024)
                    throw new IOException("Размер копии превышает 1 ГБ.");
                output.putNextEntry(new ZipEntry("photos/" + ref + ".jpg"));
                try (InputStream input = new FileInputStream(image)) {
                    if (!ref.equals(CardPhotos.copyPhoto(input, output))) throw invalid();
                }
                output.closeEntry();
            }
        }
    }

    interface PhotoConsumer { void accept(String ref, File jpeg) throws IOException; }

    void readPhotos(File cache, PhotoConsumer consumer) throws IOException {
        if (images.isEmpty()) return;
        File temp = File.createTempFile("read-photo-", ".jpg", cache);
        try {
            for (Map.Entry<String, ZipEntry> entry : images.entrySet()) {
                ZipEntry image = entry.getValue();
                try (CheckedInputStream in = checked(image); FileOutputStream out = new FileOutputStream(temp)) {
                    if (!entry.getKey().equals(CardPhotos.copyPhoto(in, out))) throw invalid();
                    checkCrc(in,image);
                }
                consumer.accept(entry.getKey(),temp);
            }
        } finally { temp.delete(); }
    }

    WalletStore.Merge restore(Context context, WalletStore store) throws IOException {
        // Decompress and validate without blocking reads of the active collection.
        File stage = new File(context.getCacheDir(),"import-images-" + UUID.randomUUID());
        if (!stage.mkdir()) throw new IOException("Не удалось подготовить фотографии.");
        Map<String,File> prepared = new HashMap<>();
        try {
            readPhotos(stage, (ref,jpeg) -> {
                CardPhotos.validateJpeg(jpeg);
                try (RandomAccessFile data = new RandomAccessFile(jpeg,"rw")) { data.getFD().sync(); }
                File ready = new File(stage,ref + ".jpg");
                if (!jpeg.renameTo(ready)) throw new IOException("Не удалось подготовить фотографию.");
                prepared.put(ref,ready);
            });
            synchronized (WalletStore.LOCK) {
                Set<String> needed = refs(store.previewImport(cards).cards);
                List<File> installed = new ArrayList<>();
                try {
                    for (Map.Entry<String,File> image : prepared.entrySet()) {
                        if (needed.contains(image.getKey()))
                            CardPhotos.install(context,image.getValue(),image.getKey(),installed);
                    }
                    return store.importAll(cards);
                } catch (IOException | RuntimeException failure) {
                    for (File file : installed) file.delete();
                    throw failure;
                }
            }
        } finally {
            for (File file : prepared.values()) file.delete();
            stage.delete();
        }
    }

    @Override public void close() throws IOException { zip.close(); }
}
