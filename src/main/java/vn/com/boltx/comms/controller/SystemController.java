package vn.com.boltx.comms.controller;

import java.time.OffsetDateTime;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import vn.com.boltx.comms.common.api.ApiResponse;

@RestController
@RequestMapping("/api/v1/system")
public class SystemController {

	private final String appName;

	public SystemController(@Value("${spring.application.name}") String appName) {
		this.appName = appName;
	}

	@GetMapping("/ping")
	public ApiResponse<Map<String, Object>> ping() {
		return ApiResponse.ok(Map.of("service", appName, "time", OffsetDateTime.now()));
	}

}
