package com.infralio.platform.storage;

import java.io.IOException;
import java.io.InputStream;

/** Raw blob store. Keys passed here are already namespaced and opaque (hash-based), never user-controlled paths. */
public interface ObjectStore {
    void put(String key, InputStream in, long sizeHint) throws IOException;
    InputStream get(String key) throws IOException;
    void delete(String key) throws IOException;
}
