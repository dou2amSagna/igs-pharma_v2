package com.igspharma.common.tenant;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Lorsqu'on change de pharmacie à l'intérieur d'une transaction (ex. création d'une pharmacie
 * par la console), les écritures en attente sont envoyées avec l'ancien contexte puis les
 * variables RLS de la connexion courante sont mises à jour.
 */
@Component
@RequiredArgsConstructor
public class RlsContextSwitcher implements TenantContext.SwitchListener {

    private final JdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager entityManager;

    @PostConstruct
    void register() {
        TenantContext.setSwitchListener(this);
    }

    @PreDestroy
    void unregister() {
        TenantContext.setSwitchListener(null);
    }

    @Override
    public void beforeSwitch() {
        if (TransactionSynchronizationManager.isActualTransactionActive() && entityManager.isJoinedToTransaction()) {
            entityManager.flush();
        }
    }

    @Override
    public void afterSwitch(TenantContext.State state) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            jdbc.queryForList("select set_config('app.tenant_id', ?, false), set_config('app.bypass_rls', ?, false)",
                    state.tenantId() == null ? "" : state.tenantId().toString(), state.bypassRls() ? "on" : "off");
        }
    }
}
