package com.infralio.platform.databases;

import java.util.UUID;

/** Decrypted, in-memory connection details. Never serialized, never logged. */
public record ConnectionSpec(UUID id, Engine engine, String host, int port, String database, String username, String password, String sslMode) {
    @Override public String toString() { return "ConnectionSpec[" + id + " " + engine + " " + host + ":" + port + "]"; }
}
