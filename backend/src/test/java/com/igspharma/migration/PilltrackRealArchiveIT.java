package com.igspharma.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Répétition d'une reprise réelle, en contrôle à blanc, dans la base jetable des tests (rien ne sort de la machine) :
 * {@code PILLTRACK_ZIP=chemin/vers/export.zip ./mvnw test -Dtest=PilltrackRealArchiveIT}. Le rapport est écrit dans
 * {@code target/pilltrack-rapport.json}. Ne s'exécute pas sans la variable (CI).
 */
@EnabledIfEnvironmentVariable(named = "PILLTRACK_ZIP", matches = ".+")
class PilltrackRealArchiveIT extends IntegrationTest {

    @Autowired PilltrackMigrationService migration;
    @Autowired TenantRepository tenants;
    @Autowired TenantAdminService tenantAdmin;

    @Test
    void dryRunOfARealArchive() throws Exception {
        byte[] zip = Files.readAllBytes(Path.of(System.getenv("PILLTRACK_ZIP")));
        Tenant t = tenants.findByCodeIgnoreCase("PH-PT-REEL").orElseGet(() -> {
            TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                    new TenantDtos.CreateTenantRequest("PH-PT-REEL", new TenantDtos.TenantInfoRequest("Répétition reprise PillTrack",
                            null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                            null, null, null, null, null, null, null,
                            new TenantDtos.OwnerRequest("titulaire", "Titulaire", "Reprise", null, null))));
            return tenants.findByCodeIgnoreCase("PH-PT-REEL").orElseThrow();
        });
        boolean all = "true".equalsIgnoreCase(System.getenv("PILLTRACK_ALL_PRODUCTS"));
        var report = TenantContext.asTenant(t.getId(), t.getCode(),
                () -> migration.run(zip, new PilltrackMigrationService.Options(false, all, false, "WAVE",
                        PilltrackMigrationService.Options.parseUnitFixes(System.getenv("PILLTRACK_UNIT_FIXES")))));
        Path out = Path.of("target", "pilltrack-rapport.json");
        Files.writeString(out, new ObjectMapper().findAndRegisterModules().enable(SerializationFeature.INDENT_OUTPUT)
                .writeValueAsString(report));
        assertThat(report.applied()).isFalse();
    }
}
