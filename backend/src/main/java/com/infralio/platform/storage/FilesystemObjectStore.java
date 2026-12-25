package com.infralio.platform.storage;

import com.infralio.platform.common.InfralioProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "infralio.storage.type", havingValue = "filesystem", matchIfMissing = true)
public class FilesystemObjectStore implements ObjectStore {
    private final Path root;

    public FilesystemObjectStore(InfralioProperties props) { this.root = Path.of(props.storage().path()).toAbsolutePath().normalize(); }

    private Path resolve(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("Invalid storage key");
        return p;
    }

    @Override
    public void put(String key, InputStream in, long sizeHint) throws IOException {
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
        try {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Override public InputStream get(String key) throws IOException { return Files.newInputStream(resolve(key)); }
    @Override public void delete(String key) throws IOException { Files.deleteIfExists(resolve(key)); }
}
