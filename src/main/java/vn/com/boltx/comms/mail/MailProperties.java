package vn.com.boltx.comms.mail;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * E-mails sent from here. {@code demo} (MAIL_DEMO): a test environment writing to real company inboxes, so every
 * e-mail written from a template says so: "[DEMO] " before the subject and a red notice on top. {@code demoCc}
 * (MAIL_DEMO_CC, comma separated): with demo on, copied on every e-mail, to follow what the environment sends.
 */
@ConfigurationProperties("app.mail")
public record MailProperties(boolean demo, List<String> demoCc) {

	public MailProperties {
		demoCc = demoCc == null ? List.of()
				: demoCc.stream().map(String::strip).filter(a -> !a.isEmpty()).distinct().toList();
	}

}
