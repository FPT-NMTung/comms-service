package vn.com.boltx.comms.document;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.stereotype.Component;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.FileTemplateResolver;

import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * The folder of TEMPLATE_DIR, the only place PDF and e-mail templates, their required fields, the stylesheet and the
 * logo are read from (the jar holds none). Every render reads the files again, so a change counts at once.
 */
@Component
public class TemplateFiles {

	private final Path dir;

	public TemplateFiles(TemplateProperties properties) {
		String dir = properties.dir();
		if (dir == null || dir.isBlank()) {
			throw new IllegalStateException("TEMPLATE_DIR chưa đặt: thư mục chứa mẫu thư và mẫu PDF");
		}
		this.dir = Path.of(dir.strip()).toAbsolutePath().normalize();
		if (!Files.isDirectory(this.dir)) {
			throw new IllegalStateException("Không thấy thư mục mẫu " + this.dir + " (TEMPLATE_DIR)");
		}
	}

	public boolean exists(String path) {
		return file(path) != null;
	}

	public byte[] read(String path) {
		Path file = file(path);
		if (file == null) {
			throw IntegrationException.permanent("Không có file " + path + " trong thư mục mẫu " + dir);
		}
		try {
			return Files.readAllBytes(file);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** The file's text, empty when there is none. */
	public String text(String path) {
		return exists(path) ? new String(read(path), StandardCharsets.UTF_8) : "";
	}

	/** Templates under {@code base} ("pdf/", "mail/"); fragments such as {@code _shared/parts} resolve there too. */
	public void configure(SpringTemplateEngine engine, String base, TemplateMode mode) {
		FileTemplateResolver resolver = new FileTemplateResolver();
		resolver.setPrefix(dir.resolve(base) + File.separator);
		resolver.setSuffix(".html");
		resolver.setTemplateMode(mode);
		resolver.setCharacterEncoding("UTF-8");
		resolver.setCacheable(false);
		engine.setTemplateResolver(resolver);
	}

	private Path file(String path) {
		Path file = dir.resolve(path).normalize();
		return file.startsWith(dir) && Files.isRegularFile(file) ? file : null;
	}

}
