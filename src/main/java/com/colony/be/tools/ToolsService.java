package com.colony.be.tools;

import com.colony.be.identity.ToolSignedIn;
import com.colony.be.tools.internal.ToolSignInRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(ToolsProperties.class)
public class ToolsService {

	private final ToolsProperties props;
	private final ToolSignInRepository signIns;

	public List<Tool> catalogue() {
		return props.catalogue();
	}

	public List<ToolSignInResponse> signedIn(UUID userId) {
		return signIns.findByUserIdOrderByLastSignedInAtDesc(userId).stream().map(s -> {
			var tool = props.catalogue().stream().filter(t -> t.id().equals(s.getToolId())).findFirst();
			return new ToolSignInResponse(s.getToolId(), tool.map(Tool::name).orElse(null), tool.map(Tool::url).orElse(null),
					s.getFirstSignedInAt(), s.getLastSignedInAt());
		}).toList();
	}

	@ApplicationModuleListener
	void on(ToolSignedIn e) {
		signIns.record(e.userId(), e.toolId(), e.at());
	}
}
