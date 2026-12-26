package com.colony.be.identity.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

// ponytail: expired and used rows are never deleted; add a scheduled cleanup if the table grows
public interface EmailChangeTokenRepository extends JpaRepository<EmailChangeToken, UUID> {

	Optional<EmailChangeToken> findByTokenHash(String tokenHash);

	/** 1 if this call consumed the token, 0 if it was already used: two concurrent confirms can't both win. */
	@Modifying
	@Query("update EmailChangeToken t set t.usedAt = CURRENT_TIMESTAMP where t.id = :id and t.usedAt is null")
	int markUsed(UUID id);

	/** A new request replaces the user's earlier links. */
	@Modifying
	@Query("update EmailChangeToken t set t.usedAt = CURRENT_TIMESTAMP where t.userId = :userId and t.usedAt is null")
	void invalidateUnused(UUID userId);
}
