package vn.com.boltx.comms.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code dir} (TEMPLATE_DIR): the folder of the templates ({@code mail/}, {@code pdf/}, {@code logo/}), see TemplateFiles. */
@ConfigurationProperties("app.templates")
public record TemplateProperties(String dir) {
}
