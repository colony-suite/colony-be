package com.colony.be.tools.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ToolSignInRepository extends JpaRepository<ToolSignIn, ToolSignIn.Key> {

	List<ToolSignIn> findByUserIdOrderByLastSignedInAtDesc(UUID userId);

	/** First sign-in inserts; later ones only move {@code last_signed_in_at}. One statement, so no race. */
	@Modifying
	@Query(nativeQuery = true, value = """
			INSERT INTO tool_sign_ins (user_id, tool_id, first_signed_in_at, last_signed_in_at) VALUES (:userId, :toolId, :at, :at)
			ON CONFLICT (user_id, tool_id) DO UPDATE SET last_signed_in_at = excluded.last_signed_in_at""")
	void record(UUID userId, String toolId, Instant at);
}
