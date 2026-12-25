package com.infralio.platform.databases;

/** Target database unreachable / timed out. The only error class the router may retry or fail over on (reads only). */
public class ConnectivityException extends RuntimeException {
    public ConnectivityException(String message, Throwable cause) { super(message, cause); }
}
