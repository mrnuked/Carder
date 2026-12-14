package ru.nukedo.cards;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.DataInput;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class CoverCacheTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File files, cache, source;
    private CoverCache drawing;

    @Before public void setup() throws IOException {
        files = tmp.newFolder("files");
        cache = tmp.newFolder("cache");
        source = new File(tmp.newFolder("files", "photos"), "a".repeat(64) + ".jpg");
        assertTrue(source.createNewFile());
        drawing = CoverCache.forPhoto(files,cache,source);
    }

    @Test public void onlyInstalledDigestPhotosAreCacheable() {
        assertNull(CoverCache.forPhoto(files,cache,new File(cache,source.getName())));
        assertNull(CoverCache.forPhoto(files,cache,new File(source.getParentFile(),"draft.jpg")));
        assertNull(CoverCache.forPhoto(files,null,source));
    }

    @Test public void failedReplacementKeepsTheLastCompleteDrawing() {
        drawing.write(out -> out.writeUTF("first"));
        drawing.write(out -> { out.writeUTF("partial"); throw new IOException("full"); });
        CoverCache reopened = CoverCache.forPhoto(files,cache,source);
        assertEquals("first",reopened.read(DataInput::readUTF));
        reopened.write(out -> out.writeUTF("second"));
        assertEquals("second",drawing.read(DataInput::readUTF));
    }

    @Test public void invalidVersionCorruptionAndTruncationAllMiss() throws IOException {
        drawing.write(out -> out.writeInt(932));
        File entry = new File(cache,"covers/" + source.getName() + ".vec");
        byte[] valid = Files.readAllBytes(entry.toPath());
        for (int i : new int[]{0,5,valid.length-1}) {
            byte[] changed = valid.clone();
            changed[i] ^= 1;
            Files.write(entry.toPath(),changed);
            assertNull(drawing.read(DataInput::readInt));
        }
        Files.write(entry.toPath(),java.util.Arrays.copyOf(valid,valid.length-1));
        assertNull(drawing.read(DataInput::readInt));
        drawing.write(out -> out.writeInt(933));
        assertEquals(Integer.valueOf(933),drawing.read(DataInput::readInt));
    }

    @Test public void deletionWhileTracingCannotResurrectAnEntry() throws IOException {
        drawing.write(out -> out.writeInt(1));
        drawing.write(out -> {
            out.writeInt(2);
            assertTrue(source.delete());
            drawing.remove();
        });
        assertTrue(source.createNewFile());
        assertNull(drawing.read(DataInput::readInt));
    }
}
