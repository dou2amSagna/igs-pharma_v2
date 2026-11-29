package com.igspharma.iam;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Toutes les requêtes sont filtrées par la RLS sur la pharmacie courante. */
public interface RoleRepository extends JpaRepository<Role, UUID> {
    List<Role> findAllByOrderByName();

    Optional<Role> findByCode(String code);

    boolean existsByCode(String code);
}
