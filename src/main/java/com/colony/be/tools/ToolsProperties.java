package com.colony.be.tools;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code colony.tools.catalogue}; the list lives in application.yml. A tool's id is its OIDC client id. */
@ConfigurationProperties("colony.tools")
record ToolsProperties(List<Tool> catalogue) {

	ToolsProperties {
		catalogue = catalogue == null ? List.of() : List.copyOf(catalogue);
	}
}
