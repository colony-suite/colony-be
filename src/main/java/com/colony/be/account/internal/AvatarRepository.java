package com.colony.be.account.internal;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AvatarRepository extends JpaRepository<Avatar, UUID> {
}
