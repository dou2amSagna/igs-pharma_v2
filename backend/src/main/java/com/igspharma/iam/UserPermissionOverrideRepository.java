package com.igspharma.iam;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserPermissionOverrideRepository extends JpaRepository<UserPermissionOverride, UUID> {
    List<UserPermissionOverride> findByUserId(UUID userId);

    Optional<UserPermissionOverride> findByUserIdAndPermissionCode(UUID userId, String permissionCode);
}
