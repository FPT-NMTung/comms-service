package vn.com.boltx.comms.file;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Where generated files are written until they are sent somewhere. */
@ConfigurationProperties("app.files")
public record FileProperties(@DefaultValue("./files") String outputDir) {
}
