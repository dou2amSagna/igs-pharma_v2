package com.igspharma.iam;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PermissionRepository extends JpaRepository<Permission, String> {
    List<Permission> findAllByOrderBySortOrder();

    List<Permission> findByMobileAllowedTrue();
}
