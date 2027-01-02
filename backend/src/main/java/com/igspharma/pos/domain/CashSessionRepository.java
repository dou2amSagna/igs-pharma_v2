package com.igspharma.pos.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CashSessionRepository extends JpaRepository<CashSession, UUID> {
    /**
     * Caisse en cours pour cet utilisateur. Une pharmacie n'a qu'une caisse ouverte à la fois, commune à tous les vendeurs :
     * chacun y vend, la vente gardant son nom. Plusieurs caisses encore ouvertes (ouvertes avant cette règle) : la sienne
     * d'abord, sinon la dernière ouverte.
     */
    default Optional<CashSession> findCurrent(UUID userId) {
        java.util.List<CashSession> open = findByStatusOrderByOpenedAt(PosEnums.SessionStatus.OPEN);
        return open.stream().filter(s -> userId != null && userId.equals(s.getCashierId())).findFirst()
                .or(() -> open.isEmpty() ? Optional.empty() : Optional.of(open.get(open.size() - 1)));
    }

    /**
     * Caisse retenue jusqu'à la fin de la vente (verrou partagé : les ventes se font en parallèle) : une clôture attend les
     * ventes en cours d'enregistrement, et une vente arrivée pendant la clôture ne trouve plus la caisse ouverte.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from CashSession s where s.id = :id and s.status = com.igspharma.pos.domain.PosEnums.SessionStatus.OPEN")
    Optional<CashSession> holdOpen(@Param("id") UUID id);

    /** Caisse verrouillée pour sa clôture. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CashSession s where s.id = :id")
    Optional<CashSession> lockById(@Param("id") UUID id);

    java.util.List<CashSession> findByStatusOrderByOpenedAt(PosEnums.SessionStatus status);

    @Query("""
            select s from CashSession s
            where (:status is null or s.status = :status)
              and (cast(:from as timestamp) is null or s.openedAt >= :from)
              and (cast(:to as timestamp) is null or s.openedAt < :to)
            order by s.openedAt desc
            """)
    Page<CashSession> search(@Param("status") PosEnums.SessionStatus status, @Param("from") Instant from,
                             @Param("to") Instant to, Pageable pageable);
}
