package com.igspharma;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** L'isolation entre pharmacies est garantie par PostgreSQL, même en SQL brut. */
class RlsIsolationIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TenantRepository tenants;
    @Autowired
    TenantAdminService tenantAdmin;

    private long count(UUID tenantId, String sql) {
        return TenantContext.asTenant(tenantId, null, () -> jdbc.queryForObject(sql, Long.class));
    }

    @Test
    void tenantsCannotSeeEachOthersData() {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        var other = TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                new TenantDtos.CreateTenantRequest("PH-RLS-0001", new TenantDtos.TenantInfoRequest("Pharmacie RLS",
                        null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                        null, null, null, null, null, null, null,
                        new TenantDtos.OwnerRequest("titulaire", "A", "B", null, null))));
        UUID otherId = other.tenant().id();

        assertThat(count(demo.getId(), "select count(*) from products")).isGreaterThan(5);
        assertThat(count(otherId, "select count(*) from products")).isZero();
        assertThat(count(otherId, "select count(*) from users")).isEqualTo(1);
        assertThat(count(demo.getId(), "select count(*) from users")).isGreaterThanOrEqualTo(7);
        // Sans contexte de pharmacie : rien n'est visible
        assertThat(jdbc.queryForObject("select count(*) from users", Long.class)).isZero();
        // Même en filtrant explicitement sur l'autre pharmacie
        assertThat(TenantContext.asTenant(otherId, null, () -> jdbc.queryForObject(
                "select count(*) from users where tenant_id = ?", Long.class, demo.getId()))).isZero();
    }

    @Test
    void writingIntoAnotherTenantIsRejected() {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        UUID foreign = UUID.randomUUID();
        assertThatThrownBy(() -> TenantContext.asTenant(demo.getId(), null, () -> jdbc.update(
                "insert into categories (id, tenant_id, name) values (gen_random_uuid(), ?, 'Intrus')",
                tenants.findAll().stream().map(Tenant::getId).filter(id -> !id.equals(demo.getId())).findFirst()
                        .orElse(foreign))))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void auditLogIsAppendOnlyAndChained() {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        assertThatThrownBy(() -> TenantContext.asTenant(demo.getId(), null,
                () -> jdbc.update("update audit_log set action = 'X'")))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> TenantContext.asTenant(demo.getId(), null,
                () -> jdbc.update("delete from audit_log")))
                .isInstanceOf(DataAccessException.class);
        Long broken = jdbc.queryForObject("select count(*) from audit_verify(?)", Long.class, demo.getId());
        assertThat(broken).isZero();
    }
}
