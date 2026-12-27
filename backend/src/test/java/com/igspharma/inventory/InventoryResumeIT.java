package com.igspharma.inventory;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.inventory.domain.InventoryCampaignRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reprise d'un inventaire validé : de nouveaux comptages (articles créés après la validation, produits inconnus devenus
 * des fiches, boîtes oubliées) sans défaire les ventes faites depuis ni remettre à zéro le reste du stock. Une pharmacie
 * neuve par test.
 */
class InventoryResumeIT extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired TenantAdminService tenantAdmin;
    @Autowired TenantRepository tenants;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired InventoryService inventory;
    @Autowired InventoryPhoneService phones;
    @Autowired InventoryReportService reports;
    @Autowired InventoryCampaignRepository campaigns;

    private Tenant tenant;
    private UUID ownerId;

    @BeforeEach
    void newPharmacy() {
        String code = "PH-REP-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var created = TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                new TenantDtos.CreateTenantRequest(code, new TenantDtos.TenantInfoRequest("Pharmacie Reprise",
                        null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                        null, null, null, null, null, null, null,
                        new TenantDtos.OwnerRequest("titulaire", "Awa", "Reprise", null, null))));
        tenant = tenants.findByCodeIgnoreCase(code).orElseThrow();
        ownerId = created.owner().user().id();
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(tenant.getId(), tenant.getCode(), false,
                TenantContext.ActorType.USER, ownerId, "Awa Reprise"), action);
    }

    /** Boîte de 3 plaquettes : prix de cession 3 000 F, prix public 4 500 F. */
    private UUID product(String code) {
        return as(() -> catalog.create(new CatalogDtos.ProductRequest("REP " + code, code, null, null, null, null, null,
                null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10, true, null,
                List.of(), null)).id());
    }

    private void count(UUID campaign, UUID product, int boxes, LocalDate expiry) {
        as(() -> inventory.addCounts(campaign, List.of(new InventoryService.CountRequest(UUID.randomUUID(), product, null, null,
                boxes, 0, null, expiry))));
    }

    /** Stock de l'article en plaquettes (3 par boîte). */
    private int units(UUID product) {
        return as(() -> jdbc.queryForObject("select coalesce(sum(sealed_boxes * 3 + loose_units), 0) from batches where product_id = ?",
                Integer.class, product));
    }

    private InventoryCampaign campaign(UUID id) {
        return as(() -> campaigns.findById(id).orElseThrow());
    }

    @Test
    void aResumeAddsNewCountsWithoutUndoingSalesNorZeroingTheRestAndCanBeCancelled() {
        LocalDate soon = LocalDate.now().plusMonths(8);
        LocalDate late = LocalDate.now().plusMonths(30);
        UUID counted = product("RES-A");
        UUID uncounted = product("RES-B");
        as(() -> stock.receive(new StockDtos.ReceiptRequest(uncounted, "B1", late, 2, 0, null, null, MovementType.RECEIPT, null, null)));

        // ---- inventaire de démarrage : A compté (5 boîtes), B non compté (remis à zéro), un produit inconnu signalé
        UUID opening = as(() -> inventory.create(new InventoryService.CampaignRequest("Démarrage", InventoryCampaign.Location.ALL,
                InventoryCampaign.Scope.FULL, null, null, "OPENING", List.of(), false, null, null, null))).id();
        as(() -> inventory.start(opening));
        count(opening, counted, 5, soon);
        as(() -> {
            phones.addUnknown(opening, new InventoryPhoneService.UnknownRequest("MORINGA BOX 12 STICK", "6001234567890", null,
                    late.toString(), new BigDecimal("2"), "R19"), "Ousmane");
            return null;
        });
        as(() -> inventory.close(opening));
        Instant firstClose = campaign(opening).getClosedAt();
        assertThat(units(counted)).isEqualTo(15);
        assertThat(units(uncounted)).isZero();
        UUID unknown = as(() -> jdbc.queryForObject("select id from inventory_unknowns where campaign_id = ?", UUID.class, opening));

        // ---- après la validation : 2 boîtes de A vendues, 1 boîte de B reçue, article créé (sans stock)
        as(() -> stock.adjust(new StockDtos.AdjustmentRequest(counted, null, -2, 0, "DAMAGED", null)));
        as(() -> stock.receive(new StockDtos.ReceiptRequest(uncounted, "B2", late, 1, 0, null, null, MovementType.RECEIPT, null, null)));
        UUID created = product("RES-C");
        UUID moringa = product("RES-MORINGA");
        // un inventaire validé n'associe plus de produit inconnu : il faut le reprendre
        assertThatThrownBy(() -> as(() -> {
            phones.resolveUnknown(opening, unknown, new InventoryPhoneService.ResolveRequest("link", moringa, null));
            return null;
        })).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVENTORY_NOT_OPEN));

        // ---- reprise : les comptages validés sont verrouillés
        var resumed = as(() -> inventory.reopen(opening));
        assertThat(resumed.resuming()).isTrue();
        assertThat(resumed.reopenCount()).isEqualTo(1);
        UUID validated = as(() -> jdbc.queryForObject("select id from inventory_counts where campaign_id = ? and product_id = ?",
                UUID.class, opening, counted));
        assertThatThrownBy(() -> as(() -> {
            phones.correct(opening, validated, new InventoryPhoneService.CorrectRequest(new BigDecimal("9"), "recount", null));
            return null;
        })).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVENTORY_STATE));
        assertThatThrownBy(() -> as(() -> {
            inventory.removeCount(opening, validated);
            return null;
        })).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVENTORY_STATE));

        // produit inconnu associé à sa fiche (créée depuis l'inventaire), boîtes de A trouvées en plus, C compté
        as(() -> {
            phones.resolveUnknown(opening, unknown, new InventoryPhoneService.ResolveRequest("link", moringa, null));
            return null;
        });
        count(opening, counted, 2, soon);
        count(opening, created, 4, late);
        // boîtes en plus sur un comptage validé (même compteur, même rayon) : usage normal de la reprise, pas un doublon
        assertThat(as(() -> inventory.duplicates(opening))).isEmpty();
        // la même quantité que le comptage validé, recomptée : sans doute les mêmes boîtes, à vérifier
        count(opening, counted, 5, soon);
        var dups = as(() -> inventory.duplicates(opening));
        assertThat(dups).hasSize(1);
        assertThat(dups.getFirst().kind()).isEqualTo(InventoryService.DUP_EXACT);
        assertThatThrownBy(() -> as(() -> inventory.close(opening)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVENTORY_DUPLICATES));
        // la saisie de la reprise se retire (le comptage validé reste)
        UUID again = as(() -> jdbc.queryForObject("select id from inventory_counts where campaign_id = ? and product_id = ? and counted_boxes = 5 order by counted_at desc limit 1",
                UUID.class, opening, counted));
        as(() -> {
            inventory.removeCount(opening, again);
            return null;
        });
        assertThat(as(() -> inventory.duplicates(opening))).isEmpty();
        as(() -> inventory.close(opening));

        // A : stock du moment (3 boîtes, les ventes restent) + 2 boîtes ; B inchangé (pas de remise à zéro) ; C et MORINGA comptés
        assertThat(units(counted)).isEqualTo(15);
        assertThat(units(uncounted)).isEqualTo(3);
        assertThat(units(created)).isEqualTo(12);
        assertThat(units(moringa)).isEqualTo(6);
        assertThat(as(() -> jdbc.queryForObject("select expiry_date from batches where product_id = ? and sealed_boxes > 0",
                LocalDate.class, moringa))).isEqualTo(late);
        InventoryCampaign done = campaign(opening);
        assertThat(done.getStatus()).isEqualTo(InventoryCampaign.Status.CLOSED);
        assertThat(done.getClosedAt()).isEqualTo(firstClose);
        assertThat(done.getCompletedAt()).isNotNull();
        assertThat(as(() -> jdbc.queryForObject("select status from inventory_unknowns where id = ?", String.class, unknown))).isEqualTo("LINKED");

        // résultats : A cumule 5 + 2 boîtes comptées ; le rapport compte les 3 articles
        assertThat(as(() -> jdbc.queryForObject("select sum(counted_units) from inventory_results where campaign_id = ? and product_id = ?",
                Integer.class, opening, counted))).isEqualTo(21);
        Map<String, Object> fig = as(() -> reports.report(opening));
        @SuppressWarnings("unchecked")
        Map<String, Object> f = (Map<String, Object>) fig.get("figures");
        assertThat(f).containsEntry("varieties", 3).containsEntry("entries", 4);
        assertThat(((Number) f.get("costValue")).longValue()).isEqualTo(7 * 3000 + 4 * 3000 + 2 * 3000);
        assertThat(as(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'INVENTORY_COMPLETED' and entity_id = ?",
                Integer.class, opening.toString()))).isEqualTo(1);

        // ---- seconde reprise annulée : ses comptages sont retirés, l'inventaire redevient validé, stock inchangé
        as(() -> inventory.reopen(opening));
        count(opening, uncounted, 7, late);
        var cancelled = as(() -> inventory.cancel(opening));
        assertThat(cancelled.status()).isEqualTo(InventoryCampaign.Status.CLOSED);
        assertThat(cancelled.reopenCount()).isEqualTo(2);
        assertThat(units(uncounted)).isEqualTo(3);
        assertThat(as(() -> jdbc.queryForObject("select count(*) from inventory_counts where campaign_id = ?", Integer.class, opening)))
                .isEqualTo(4);
        assertThat(as(() -> jdbc.queryForObject("select status from inventory_unknowns where id = ?", String.class, unknown))).isEqualTo("LINKED");
        assertThat(as(() -> reports.report(opening))).isNotNull();
    }

    @Test
    void anInventoryImportedFromTheOldSoftwareOrStillOpenCannotBeResumed() {
        UUID open = as(() -> inventory.create(new InventoryService.CampaignRequest("Rayon R1", InventoryCampaign.Location.ALL,
                InventoryCampaign.Scope.PARTIAL, null, null, "STOCK", List.of("R1"), false, null, null, null))).id();
        assertThatThrownBy(() -> as(() -> inventory.reopen(open)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVENTORY_STATE));
        as(() -> inventory.start(open));
        count(open, product("RES-I"), 1, null);
        as(() -> inventory.close(open));
        as(() -> jdbc.update("update inventory_campaigns set legacy_ref = 'MD-INV-9' where id = ?", open));
        assertThatThrownBy(() -> as(() -> inventory.reopen(open)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVENTORY_STATE));
    }
}
