package vn.com.boltx.comms.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * E-mails written here from a template. {@code demo} (MAIL_DEMO): a test environment writing to real company inboxes,
 * so every such e-mail says so: "[DEMO] " before the subject and a red notice on top.
 */
@ConfigurationProperties("app.mail")
public record MailProperties(boolean demo) {
}
