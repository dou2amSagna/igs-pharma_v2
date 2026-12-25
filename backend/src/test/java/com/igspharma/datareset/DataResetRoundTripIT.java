package com.igspharma.datareset;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.demo.DemoEnrichment;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Aller-retour complet sur la pharmacie de démonstration, la plus fournie de la base de test (ventes, caisses, BL,
 * commandes, inventaires, dépôts, crédits, tiers payant, dépenses... laissés par les autres tests, d'où l'ordre : avant
 * dernier) : tout réinitialiser vide chaque table des groupes sans toucher aux autres ; tout restaurer rend chaque table
 * de la pharmacie identique, ligne pour ligne et colonne pour colonne. Le tout dans une transaction annulée à la fin :
 * la démo reste intacte quoi qu'il arrive.
 */
@Order(Integer.MAX_VALUE - 1)
class DataResetRoundTripIT extends IntegrationTest {

    @Autowired DataResetService service;
    @Autowired DemoEnrichment enrichment;
    @Autowired JdbcTemplate jdbc;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager txManager;
    @Value("${igs.demo.password}") String demoPassword;

    /** Tables qui changent par construction : journal d'audit et archive elle-même. */
    private static final Set<String> BOOKKEEPING = Set.of("audit_log", "data_resets", "data_reset_rows");

    @Test
    void resettingEverythingThenRestoringEverythingGivesBackTheSameData() throws Exception {
        // lancé seul, ce test n'a que la démo de base : on lui ajoute l'activité de démonstration (livraisons, dépenses,
        // personnel, paie, deux mois de caisses et de ventes) ; dans la suite complète elle est déjà là (rien n'est refait)
        ReflectionTestUtils.setField(enrichment, "enrich", true);
        try {
            enrichment.run(null);
        } finally {
            ReflectionTestUtils.setField(enrichment, "enrich", false);
        }
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        UUID tid = demo.getId();
        UUID owner = TenantContext.call(TenantContext.system(tid, demo.getCode()),
                () -> users.findByUsernameIgnoreCase("titulaire").orElseThrow().getId());
        List<String> all = Arrays.stream(DataResetPlan.Category.values()).map(Enum::name).toList();
        TenantContext.run(new TenantContext.State(tid, demo.getCode(), false, TenantContext.ActorType.USER, owner, "Titulaire"),
                () -> new TransactionTemplate(txManager).executeWithoutResult(tx -> {
                    tx.setRollbackOnly();
                    // ce qui empêcherait la réinitialisation (annulé avec le reste à la fin du test)
                    jdbc.update("update cash_sessions set status = 'CLOSED', closed_at = coalesce(closed_at, now()) where tenant_id = ? and status = 'OPEN'", tid);
                    jdbc.update("update inventory_campaigns set status = 'CANCELLED' where tenant_id = ? and status = 'IN_PROGRESS'", tid);
                    jdbc.update("update stock_controls set status = 'CANCELLED' where tenant_id = ? and status = 'OPEN'", tid);
                    jdbc.update("update depot_sessions set closed_at = now() where tenant_id = ? and closed_at is null", tid);

                    Map<String, String> before = snapshot(tid);
                    long planRows = DataResetPlan.resetTables().stream().filter(t -> !t.equals("product_reserves"))
                            .mapToLong(t -> rows(t, tid)).sum();
                    assertThat(planRows).as("la démo a des données à effacer").isGreaterThan(200);
                    assertThat(rows("sales", tid)).isPositive();
                    assertThat(rows("deliveries", tid)).isPositive();
                    assertThat(rows("batches", tid)).isPositive();

                    var archive = service.reset(new DataResetService.ResetRequest(all, true, "Aller-retour", demoPassword));
                    for (String t : DataResetPlan.resetTables()) {
                        if (t.equals("product_reserves")) {
                            assertThat(jdbc.queryForObject("select coalesce(sum(reserve_boxes), 0) from product_reserves where tenant_id = ?",
                                    Long.class, tid)).as("réserve vidée").isZero();
                        } else {
                            assertThat(rows(t, tid)).as(t + " vidée").isZero();
                        }
                    }
                    Map<String, String> afterReset = snapshot(tid);
                    Set<String> changed = new TreeSet<>();
                    before.forEach((t, sum) -> {
                        if (!sum.equals(afterReset.get(t))) {
                            changed.add(t);
                        }
                    });
                    changed.removeAll(DataResetPlan.resetTables());
                    changed.removeAll(BOOKKEEPING);
                    changed.removeAll(Set.of("counters", "document_sequences"));
                    assertThat(changed).as("tables gardées modifiées par la réinitialisation").isEmpty();

                    var restored = service.restore(archive.id(), new DataResetService.RestoreRequest(all, demoPassword));
                    assertThat(restored.status()).isEqualTo("RESTORED");
                    Map<String, String> after = snapshot(tid);
                    Map<String, String> differences = new TreeMap<>();
                    before.forEach((t, sum) -> {
                        if (!BOOKKEEPING.contains(t) && !sum.equals(after.get(t))) {
                            differences.put(t, sum + " -> " + after.get(t));
                        }
                    });
                    assertThat(differences).as("tables différentes après la restauration complète").isEmpty();
                    assertThat(jdbc.queryForObject("select count(*) from data_reset_rows where reset_id = ?", Long.class,
                            archive.id())).as("archive vidée une fois tout restauré").isZero();

                    // achats + stock archivés, puis rendus un groupe à la fois dans le désordre : les BL reviennent avant
                    // le stock (leurs lots reviennent à zéro), le stock en dernier leur rend leurs quantités
                    var achats = service.reset(new DataResetService.ResetRequest(
                            List.of("APPRO", "ORDERS", "INVENTORIES", "STOCK"), false, "Achats", demoPassword));
                    service.restore(achats.id(), new DataResetService.RestoreRequest(List.of("APPRO"), demoPassword));
                    assertThat(rows("delivery_lines", tid)).isPositive();
                    assertThat(jdbc.queryForObject("select coalesce(sum(abs(sealed_boxes) + abs(loose_units)), 0) from batches "
                            + "where tenant_id = ?", Long.class, tid)).as("BL revenus, stock toujours à zéro").isZero();
                    service.restore(achats.id(), new DataResetService.RestoreRequest(List.of("INVENTORIES"), demoPassword));
                    service.restore(achats.id(), new DataResetService.RestoreRequest(List.of("ORDERS"), demoPassword));
                    assertThat(service.restore(achats.id(), new DataResetService.RestoreRequest(List.of("STOCK"), demoPassword))
                            .status()).isEqualTo("RESTORED");
                    Map<String, String> back = snapshot(tid);
                    Map<String, String> partial = new TreeMap<>();
                    before.forEach((t, sum) -> {
                        if (!BOOKKEEPING.contains(t) && !sum.equals(back.get(t))) {
                            partial.put(t, sum + " -> " + back.get(t));
                        }
                    });
                    assertThat(partial).as("tables différentes après la restauration groupe par groupe").isEmpty();
                }));
    }

    private long rows(String table, UUID tid) {
        Long n = jdbc.queryForObject("select count(*) from " + table + " where tenant_id = ?", Long.class, tid);
        return n == null ? 0 : n;
    }

    /** Empreinte de chaque table de la pharmacie : nombre de lignes + empreinte du contenu, indépendante de l'ordre. */
    private Map<String, String> snapshot(UUID tid) {
        Map<String, String> out = new TreeMap<>();
        for (String t : jdbc.queryForList("""
                select c.relname::text from pg_class c
                where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p')
                  and exists (select 1 from information_schema.columns k where k.table_schema = 'public'
                              and k.table_name = c.relname and k.column_name = 'tenant_id')
                order by 1""", String.class)) {
            out.put(t, jdbc.queryForObject("select count(*) || ':' || coalesce(md5(string_agg(h, '' order by h)), '') "
                    + "from (select md5(to_jsonb(t)::text) as h from " + t + " t where t.tenant_id = ?) x", String.class, tid));
        }
        return out;
    }
}
