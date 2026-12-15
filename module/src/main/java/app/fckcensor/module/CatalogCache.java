package app.fckcensor.module;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class CatalogCache {
    private CatalogCache() {}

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
