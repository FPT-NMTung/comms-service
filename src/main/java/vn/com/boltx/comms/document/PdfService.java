package vn.com.boltx.comms.document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import vn.com.boltx.comms.integration.common.IntegrationException;

/** XHTML to PDF with the configured fonts embedded (family "Body"). */
@Component
public class PdfService {

	private final PdfProperties props;

	public PdfService(PdfProperties props) {
		this.props = props;
	}

	public byte[] render(String xhtml) {
		PdfRendererBuilder builder = new PdfRendererBuilder();
		builder.useFastMode();
		font(builder, props.fontRegular(), 400, FontStyle.NORMAL);
		font(builder, props.fontBold(), 700, FontStyle.NORMAL);
		font(builder, props.fontItalic(), 400, FontStyle.ITALIC);
		builder.withHtmlContent(xhtml, null);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try {
			builder.toStream(out);
			builder.run();
		}
		catch (IOException | RuntimeException ex) {
			throw IntegrationException.permanent("Không dựng được PDF: " + ex.getMessage());
		}
		return out.toByteArray();
	}

	private static void font(PdfRendererBuilder builder, Resource resource, int weight, FontStyle style) {
		if (!resource.exists()) {
			throw IntegrationException.permanent("Thiếu font PDF: " + resource);
		}
		builder.useFont(() -> open(resource), "Body", weight, style, true);
	}

	private static InputStream open(Resource resource) {
		try {
			return resource.getInputStream();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
