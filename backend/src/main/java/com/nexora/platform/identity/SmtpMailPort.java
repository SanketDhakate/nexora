package com.nexora.platform.identity;

import com.nexora.platform.common.NexoraProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "nexora.mail.mode", havingValue = "smtp")
public class SmtpMailPort implements MailPort {
    private final JavaMailSender sender;
    private final String from;

    public SmtpMailPort(JavaMailSender sender, NexoraProperties props) {
        this.sender = sender;
        this.from = props.mail().from();
    }

    @Override
    public void send(String to, String subject, String body) {
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(from);
        m.setTo(to);
        m.setSubject(subject);
        m.setText(body);
        sender.send(m);
    }
}
