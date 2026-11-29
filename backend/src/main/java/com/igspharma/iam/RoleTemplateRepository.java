package com.igspharma.iam;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RoleTemplateRepository extends JpaRepository<RoleTemplate, String> {
    List<RoleTemplate> findAllByOrderBySortOrder();
}
