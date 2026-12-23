package com.colony.be.account.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LinkedIdentityRepository extends JpaRepository<LinkedIdentity, UUID> {

	Optional<LinkedIdentity> findByProviderAndProviderUserId(String provider, String providerUserId);

	List<LinkedIdentity> findByUserIdOrderByLinkedAt(UUID userId);

	boolean existsByUserIdAndProvider(UUID userId, String provider);

	boolean existsByUserIdAndProviderNot(UUID userId, String provider);

	long deleteByUserIdAndProvider(UUID userId, String provider);
}
