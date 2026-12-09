package vn.com.boltx.comms.document.paper;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A printed paper whose data is built here, not by the sender: approval sends the request as it is (request__document_input:
 * variant, request, company, project, requester, steps, payload) and the paper reads it into the display-ready data of its
 * template. Never fails on what users typed; a value it cannot read is shown as missing.
 */
public interface Paper {

	String template();

	int version();

	ObjectNode build(JsonNode input);

}
