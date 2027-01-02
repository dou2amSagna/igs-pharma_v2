package com.igspharma.support;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Une seule caisse ouverte par pharmacie : les tests partagent la pharmacie de démonstration, celui qui a besoin de sa
 * propre caisse referme d'abord celle laissée par un autre.
 */
public final class Tills {

    private Tills() {
    }

    /** Referme les caisses ouvertes de la pharmacie du contexte courant (à appeler sous {@code TenantContext}). */
    public static int closeAll(JdbcTemplate jdbc) {
        return jdbc.update("update cash_sessions set status = 'CLOSED', closed_at = now()"
                + " where status = 'OPEN' and tenant_id = current_setting('app.tenant_id', true)::uuid");
    }
}
