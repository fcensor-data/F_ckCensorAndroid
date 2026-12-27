package app.fckcensor.module;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class CatalogCacheTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void acceptsExactlyMaxBytes() throws IOException {
        byte[] data = new byte[CatalogCache.MAX_BYTES];
        assertEquals(data.length, CatalogCache.read(new ByteArrayInputStream(data)).length());
    }

    @Test public void rejectsOneExtraByteEvenWithMultibyteText() {
        byte[] data = new byte[CatalogCache.MAX_BYTES + 1];
        data[0] = (byte) 0xD0;
        data[1] = (byte) 0xAF; // Я занимает два байта в UTF-8.
        assertThrows(IOException.class, () -> CatalogCache.read(new ByteArrayInputStream(data)));
    }

    @Test public void replacesExistingCatalog() throws IOException {
        Path cache = folder.getRoot().toPath().resolve("list.json");
        CatalogCache.save(cache, new ByteArrayInputStream(new byte[]{1, 2, 3}));
        CatalogCache.save(cache, new ByteArrayInputStream(new byte[]{4}));
        assertArrayEquals(new byte[]{4}, Files.readAllBytes(cache));
    }

    @Test public void interruptedCopyPreservesPreviousCatalog() throws IOException {
        Path cache = folder.newFile("list.json").toPath();
        byte[] previous = {1, 2, 3};
        Files.write(cache, previous);
        InputStream broken = new InputStream() {
            int remaining = 65536;

            @Override public int read() throws IOException {
                if (remaining-- <= 0) throw new IOException("interrupted");
                return 42;
            }
        };
        assertThrows(IOException.class, () -> CatalogCache.save(cache, broken));
        assertArrayEquals(previous, Files.readAllBytes(cache));
        assertArrayEquals(new String[]{"list.json"}, folder.getRoot().list());
    }
}
