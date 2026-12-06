package com.igspharma.support;

import com.igspharma.common.tenant.RlsContextSwitcher;
import com.igspharma.common.tenant.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base des tests d'intégration : PostgreSQL 16 réel (Testcontainers), migrations Flyway jouées avec
 * le super-utilisateur du conteneur, application connectée avec le rôle non propriétaire
 * {@code igs_app} pour que la Row Level Security s'applique comme en production.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("igs_test")
            .withUsername("owner")
            .withPassword("owner")
            .withInitScript("db/test-init.sql");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "igs_app");
        registry.add("spring.datasource.password", () -> "igs_app");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.placeholders.appRole", () -> "igs_app");
    }

    @Autowired
    private RlsContextSwitcher rlsContextSwitcher;

    /**
     * Le relais RLS est enregistré dans une variable statique : quand un test démarre un second contexte Spring
     * (propriétés différentes), il remplace celui du premier. On rebranche donc celui du contexte du test.
     */
    @BeforeEach
    void bindRlsSwitcherOfThisContext() {
        TenantContext.setSwitchListener(rlsContextSwitcher);
    }
}
