package vn.com.boltx.comms.document.paper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Inputs approval queued in its test 114 (request__document_input), dates fixed. */
public final class PaperFixtures {

	static final JsonMapper JSON = JsonMapper.builder().build();

	private PaperFixtures() {
	}

	public static ObjectNode input(String template) {
		try (InputStream in = PaperFixtures.class.getResourceAsStream("/paper/" + template + ".input.json")) {
			return (ObjectNode) JSON.readTree(in);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	static ObjectNode payload(ObjectNode input) {
		return (ObjectNode) input.get("payload");
	}

}
