package com.infralio.platform.identity;

/** Outbound mail abstraction. Implementations throw (RuntimeException) on failure so callers can retry. */
public interface MailPort {
    void send(String to, String subject, String body);
}
