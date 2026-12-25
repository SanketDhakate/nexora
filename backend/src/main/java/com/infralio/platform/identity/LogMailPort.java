package com.infralio.platform.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Dev-only mail sink. Logs the message including any link, so run with infralio.mail.mode=log only in local/dev. */
@Component
@ConditionalOnProperty(name = "infralio.mail.mode", havingValue = "log", matchIfMissing = true)
public class LogMailPort implements MailPort {
    private static final Logger log = LoggerFactory.getLogger(LogMailPort.class);

    @Override
    public void send(String to, String subject, String body) {
        log.info("[mail:log] to={} subject={} body={}", to, subject, body);
    }
}
