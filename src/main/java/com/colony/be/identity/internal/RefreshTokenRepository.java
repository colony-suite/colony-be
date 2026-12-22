package com.colony.be.identity.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

	Optional<RefreshToken> findByTokenHash(String tokenHash);

	/** 1 if this call consumed the token, 0 if it was already used: two concurrent refreshes can't both win. */
	@Modifying
	@Query("update RefreshToken t set t.used = true where t.id = :id and t.used = false")
	int markUsed(UUID id);

	@Modifying
	@Query("update RefreshToken t set t.revoked = true where t.familyId = :familyId")
	void revokeFamily(UUID familyId);
}
