package vn.com.boltx.comms.integration.cms;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The CMS document store. A blank {@code url}, {@code token} or {@code rootFolderId} turns it off and the FILE channel
 * only writes to disk. {@code rootFolderId} is the folder ("Hồ sơ phê duyệt") under which approval's tree is built;
 * the CMS team creates it. The token lives in the environment, never in the repository. A folder lock is held while
 * CMS answers, so the read timeout stays short.
 */
@ConfigurationProperties("app.integrations.cms")
public record CmsProperties(
		String url,
		String token,
		String rootFolderId,
		@DefaultValue("PUBLIC") String docType,
		@DefaultValue("3s") Duration connectTimeout,
		@DefaultValue("20s") Duration readTimeout,
		@DefaultValue("60s") Duration lockWait) {

	public static final String ENABLED = "!'${app.integrations.cms.url:}'.isBlank()"
			+ " && !'${app.integrations.cms.token:}'.isBlank()"
			+ " && !'${app.integrations.cms.root-folder-id:}'.isBlank()";

}
