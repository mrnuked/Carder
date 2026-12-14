package ru.nukedo.cards;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/** Rebuildable vector data only. The immutable photo's digest identifies the drawing. */
final class CoverCache {
    private static final int VERSION = 0x56454301;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private final File source, entry;

    static CoverCache forPhoto(File files, File cache, File source) {
        if (cache == null || !new File(files, "photos").equals(source.getParentFile())
                || !source.getName().matches("[0-9a-f]{64}\\.jpg")) return null;
        return new CoverCache(source, cache);
    }

    private CoverCache(File source, File cache) {
        this.source = source;
        entry = new File(new File(cache, "covers"), source.getName() + ".vec");
    }

    void remove() { entry.delete(); }

    interface Reader<T> { T read(DataInput in) throws IOException; }
    interface Writer { void write(DataOutput out) throws IOException; }

    private CRC32 checksum() {
        CRC32 crc = new CRC32();
        crc.update(source.getName().getBytes(StandardCharsets.US_ASCII));
        return crc;
    }

    <T> T read(Reader<T> reader) {
        if (!source.isFile() || entry.length() < 8 || entry.length() > MAX_BYTES) return null;
        CRC32 crc = checksum();
        try (DataInputStream in = new DataInputStream(new CheckedInputStream(
                new BufferedInputStream(new FileInputStream(entry)), crc))) {
            if (in.readInt() != VERSION) return null;
            T drawing = reader.read(in);
            int expected = (int) crc.getValue();
            return in.readInt() == expected && in.read() == -1 ? drawing : null;
        } catch (IOException ignored) {
            return null;
        }
    }

    void write(Writer writer) {
        File directory = entry.getParentFile(), temp = null;
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) return;
        try {
            temp = File.createTempFile("drawing-", ".tmp", directory);
            CRC32 crc = checksum();
            try (DataOutputStream out = new DataOutputStream(new CheckedOutputStream(
                    new BufferedOutputStream(new FileOutputStream(temp)), crc))) {
                out.writeInt(VERSION);
                writer.write(out);
                out.writeInt((int) crc.getValue());
            }
            // Only commit under the wallet lock. A deletion during tracing must win.
            synchronized (WalletStore.LOCK) {
                if (source.isFile() && temp.length() <= MAX_BYTES && temp.renameTo(entry)) temp = null;
            }
        } catch (IOException ignored) {
            // The drawing in memory is still usable even if Android evicts the directory.
        } finally {
            if (temp != null) temp.delete();
        }
    }
}
