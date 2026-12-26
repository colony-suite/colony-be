package com.colony.be.identity.internal;

import java.time.Instant;
import java.util.List;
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

	/** One row per active session: rotated tokens are marked used, so only the family's newest one is left. */
	List<RefreshToken> findByUserIdAndUsedFalseAndRevokedFalseAndExpiresAtAfterOrderByCreatedAtDesc(UUID userId, Instant now);

	/** Any unrevoked token of the user's session: they all carry its sessionCreatedAt. */
	Optional<RefreshToken> findFirstByUserIdAndFamilyIdAndRevokedFalse(UUID userId, UUID familyId);

	/** 0 if the family isn't this user's (or doesn't exist). */
	@Modifying
	@Query("update RefreshToken t set t.revoked = true where t.userId = :userId and t.familyId = :familyId and t.revoked = false")
	int revokeFamily(UUID userId, UUID familyId);

	@Modifying
	@Query("update RefreshToken t set t.revoked = true where t.userId = :userId and t.familyId <> :keep and t.revoked = false")
	void revokeOtherFamilies(UUID userId, UUID keep);

	@Modifying
	@Query("update RefreshToken t set t.revoked = true where t.userId = :userId and t.revoked = false")
	void revokeAll(UUID userId);
}
