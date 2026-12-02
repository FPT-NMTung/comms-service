package vn.com.boltx.comms.document;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.io.Resource;

/**
 * Fonts embedded in generated PDFs. They must cover Vietnamese; point each at a file ({@code file:/path/Font.ttf}) or a
 * classpath resource. Only TrueType or OpenType files work.
 */
@ConfigurationProperties("app.pdf")
public record PdfProperties(
		@DefaultValue("classpath:fonts/TimesNewRoman-Regular.ttf") Resource fontRegular,
		@DefaultValue("classpath:fonts/TimesNewRoman-Bold.ttf") Resource fontBold,
		@DefaultValue("classpath:fonts/TimesNewRoman-Italic.ttf") Resource fontItalic) {
}
