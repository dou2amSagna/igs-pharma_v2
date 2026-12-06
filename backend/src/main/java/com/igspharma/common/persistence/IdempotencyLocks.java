package com.igspharma.common.persistence;

import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Objects;
import java.util.UUID;

/**
 * Verrous transactionnels PostgreSQL ({@code pg_advisory_xact_lock}) sur les identifiants
 * d'idempotence générés par les postes (ventes, comptages hors ligne). Deux renvois simultanés du
 * même envoi sont sérialisés : le second attend la validation du premier puis le retrouve, au lieu
 * d'échouer sur la contrainte d'unicité. Les verrous sont libérés à la fin de la transaction.
 */
@Component
@RequiredArgsConstructor
public class IdempotencyLocks {

    private final JdbcTemplate jdbc;

    /** Verrouille une clé dans la transaction courante (obligatoire). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String scope, UUID clientUuid) {
        if (clientUuid == null) {
            return;
        }
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))::text", String.class,
                key(scope, clientUuid));
    }

    /** Verrouille plusieurs clés, toujours dans le même ordre pour éviter les interblocages. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAll(String scope, Collection<UUID> clientUuids) {
        clientUuids.stream().filter(Objects::nonNull).distinct().sorted().forEach(u -> lock(scope, u));
    }

    private static String key(String scope, UUID clientUuid) {
        return scope + ":" + TenantContext.requireTenantId() + ":" + clientUuid;
    }
}
