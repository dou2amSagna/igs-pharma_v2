package com.igspharma.iam;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/** Toutes les requêtes sont filtrées par la RLS sur la pharmacie courante. */
public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    long countByStatus(User.Status status);

    @Query("""
            select u from User u
            where (:q is null or lower(u.username) like lower(concat('%', cast(:q as string), '%'))
                   or lower(u.firstName) like lower(concat('%', cast(:q as string), '%'))
                   or lower(u.lastName) like lower(concat('%', cast(:q as string), '%')))
              and (:status is null or u.status = :status)
            """)
    Page<User> search(@Param("q") String q, @Param("status") User.Status status, Pageable pageable);
}
