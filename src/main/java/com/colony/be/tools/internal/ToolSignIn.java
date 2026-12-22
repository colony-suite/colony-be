package com.colony.be.tools.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "tool_sign_ins")
@IdClass(ToolSignIn.Key.class)
@Getter
@NoArgsConstructor
public class ToolSignIn {

	@Id
	private UUID userId;
	@Id
	private String toolId;
	private Instant firstSignedInAt;
	private Instant lastSignedInAt;

	public record Key(UUID userId, String toolId) implements Serializable {
	}
}
