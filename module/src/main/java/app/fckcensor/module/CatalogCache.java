package app.fckcensor.module;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class CatalogCache {
    static final int MAX_BYTES = 4 * 1024 * 1024;

    private CatalogCache() {}

    // Ограничиваем фактически прочитанные данные, даже если Content-Length отсутствует.
    static String read(InputStream input) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (n > MAX_BYTES - data.size()) {
                throw new IOException("Размер каталога превышает " + MAX_BYTES + " байт");
            }
            data.write(buffer, 0, n);
        }
        return data.toString("UTF-8");
    }

    static void save(Path cache, InputStream data) throws IOException {
        // В том же каталоге, чтобы переименование не пересекало границу файловой системы.
        Path pending = Files.createTempFile(cache.getParent(), "fkc_list_", ".tmp");
        try {
            Files.copy(data, pending, StandardCopyOption.REPLACE_EXISTING);
            Files.move(pending, cache, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
