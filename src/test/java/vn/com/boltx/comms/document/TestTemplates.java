package vn.com.boltx.comms.document;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The repo's templates/ folder, the one tests render with (Maven runs them from the project folder). */
public final class TestTemplates {

	public static final Path DIR = Path.of("templates");

	private TestTemplates() {
	}

	public static TemplateFiles files() {
		return new TemplateFiles(new TemplateProperties(DIR.toString()));
	}

	public static String text(String path) {
		try {
			return Files.readString(DIR.resolve(path));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
