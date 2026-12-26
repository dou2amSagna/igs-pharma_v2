package com.igspharma.security;

import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Garde-fou du schéma : toute table rattachée à une pharmacie doit être protégée par la Row Level
 * Security, et toute nouvelle table doit être classée explicitement (globale ou pharmacie). Un oubli
 * dans une migration fait échouer ce test.
 */
class SchemaSecurityIT extends IntegrationTest {

    /** Référentiels plateforme sans colonne tenant_id (lecture commune, écriture console). */
    static final Set<String> GLOBAL_TABLES = Set.of(
            "ai_knowledge", "commercial_counters", "commercial_settings", "currencies", "currency_denominations", "dico_content_access", "flyway_schema_history", "global_categories",
            "global_product_codes", "global_products", "global_suppliers", "message_types", "permissions",
            "platform_security", "platform_ai", "platform_users", "platform_whatsapp", "reference_values", "role_template_permissions", "role_templates",
            "supplier_exchange_profiles", "tenants");

    /**
     * Tables avec tenant_id volontairement sans RLS : recherche par empreinte avant de connaître la
     * pharmacie (jetons), ou file traitée par le système (emails). Jamais exposées par une API tenant.
     */
    static final Set<String> TENANT_TABLES_WITHOUT_RLS = Set.of("refresh_tokens", "device_enrollments", "email_outbox",
            "email_attachments");

    @Autowired
    JdbcTemplate jdbc;

    private Set<String> tables(String sql) {
        return new TreeSet<>(jdbc.queryForList(sql, String.class));
    }

    private static final String ALL_TABLES = """
            select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
            where n.nspname = 'public' and c.relkind in ('r', 'p')
            """;

    private static final String TENANT_TABLES = ALL_TABLES + """
             and exists (select 1 from information_schema.columns k
                         where k.table_schema = 'public' and k.table_name = c.relname and k.column_name = 'tenant_id')
            """;

    @Test
    void everyTableIsClassified() {
        Set<String> unclassified = tables(ALL_TABLES);
        unclassified.removeAll(tables(TENANT_TABLES));
        unclassified.removeAll(GLOBAL_TABLES);
        assertThat(unclassified)
                .as("Nouvelle table sans tenant_id : l'ajouter à GLOBAL_TABLES si elle est vraiment globale, "
                        + "sinon lui ajouter tenant_id + RLS")
                .isEmpty();
    }

    @Test
    void everyTenantTableHasRowLevelSecurityAndTenantPolicy() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select c.relname as name, c.relrowsecurity as rls,
                       (select count(*) from pg_policies p where p.schemaname = 'public' and p.tablename = c.relname) as policies,
                       (select count(*) from pg_policies p where p.schemaname = 'public' and p.tablename = c.relname
                          and (p.qual is null or p.qual not like '%app_tenant_matches%')
                          and (p.with_check is null or p.with_check not like '%app_tenant_matches%')) as weak_policies
                from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'public' and c.relkind in ('r', 'p')
                  and exists (select 1 from information_schema.columns k
                              where k.table_schema = 'public' and k.table_name = c.relname and k.column_name = 'tenant_id')
                """);
        Set<String> unprotected = new TreeSet<>();
        for (Map<String, Object> r : rows) {
            String name = (String) r.get("name");
            if (TENANT_TABLES_WITHOUT_RLS.contains(name)) {
                continue;
            }
            boolean rls = (Boolean) r.get("rls");
            long policies = ((Number) r.get("policies")).longValue();
            long weak = ((Number) r.get("weak_policies")).longValue();
            if (!rls || policies == 0 || weak > 0) {
                unprotected.add(name + " (rls=" + rls + ", policies=" + policies + ", sans app_tenant_matches=" + weak + ")");
            }
        }
        assertThat(unprotected).as("Tables de pharmacie sans isolation RLS").isEmpty();
        assertThat(tables(TENANT_TABLES)).as("Exceptions RLS obsolètes").containsAll(TENANT_TABLES_WITHOUT_RLS);
    }

    @Test
    void applicationRoleCannotBypassRowLevelSecurity() {
        Map<String, Object> role = jdbc.queryForMap(
                "select rolsuper, rolbypassrls from pg_roles where rolname = current_user");
        assertThat(role.get("rolsuper")).isEqualTo(false);
        assertThat(role.get("rolbypassrls")).isEqualTo(false);
        // Un propriétaire de table échappe à la RLS (sauf FORCE) : l'application ne doit posséder aucune table
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'public' and c.relowner = (select oid from pg_roles where rolname = current_user)
                """, Long.class)).isZero();
    }

    @Test
    void applicationRoleCannotAlterAuditOrReferenceData() {
        assertThat(jdbc.queryForObject("select has_table_privilege(current_user, 'audit_log', 'UPDATE')"
                + " or has_table_privilege(current_user, 'audit_log', 'DELETE')"
                + " or has_table_privilege(current_user, 'audit_log', 'TRUNCATE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("select has_table_privilege(current_user, 'flyway_schema_history', 'INSERT')"
                + " or has_table_privilege(current_user, 'flyway_schema_history', 'UPDATE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("select has_schema_privilege(current_user, 'public', 'CREATE')", Boolean.class))
                .as("Le rôle applicatif ne doit pas pouvoir créer d'objets").isFalse();
    }
}
