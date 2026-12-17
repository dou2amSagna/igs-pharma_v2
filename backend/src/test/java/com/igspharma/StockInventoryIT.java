package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.inventory.InventoryService;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stock par lot (boîte / détail CH, FEFO) et inventaire de bout en bout, dans le contexte d'une pharmacie. */
class StockInventoryIT extends IntegrationTest {

    @Autowired
    TenantRepository tenants;
    @Autowired
    CatalogService catalog;
    @Autowired
    StockService stock;
    @Autowired
    InventoryService inventory;
    @Autowired
    com.igspharma.stock.domain.BatchRepository batchRepo;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                TenantContext.ActorType.SYSTEM, null, "test"), action);
    }

    private UUID newRetailProduct(String code) {
        return asDemo(() -> catalog.create(new CatalogDtos.ProductRequest("Test " + code, code, "Molécule", "10 mg",
                "Comprimé", "B/30", null, null, null, null, null, false, false, null, 3000L, 4500L, true, 3,
                "plaquette", 1600L, 2, 10, true, null, List.of(), null)).id());
    }

    @Test
    void deconditioningAndFefoAdjustment() {
        UUID pid = newRetailProduct("IT-FEFO");
        asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "LATE", LocalDate.now().plusYears(2), 5, 0, null,
                null, MovementType.RECEIPT, null, null)));
        var afterSoon = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "SOON", LocalDate.now().plusMonths(2),
                2, 0, null, null, MovementType.RECEIPT, null, null)));
        assertThat(afterSoon.batches().getFirst().lotNumber()).isEqualTo("SOON");

        // Sortie de 4 plaquettes au détail : le lot SOON est ouvert en premier
        var adjusted = asDemo(() -> stock.adjust(new StockDtos.AdjustmentRequest(pid, null, 0, -4, "DAMAGED", null)));
        var soon = adjusted.batches().stream().filter(b -> b.lotNumber().equals("SOON")).findFirst().orElseThrow();
        assertThat(soon.sealedBoxes()).isZero();
        assertThat(soon.looseUnits()).isEqualTo(2);
        assertThat(adjusted.totalUnits()).isEqualTo(7 * 3 - 4);

        assertThatThrownBy(() -> asDemo(() -> stock.adjust(new StockDtos.AdjustmentRequest(pid, null, -100, 0,
                "DAMAGED", null)))).isInstanceOf(ApiException.class);
    }

    @Test
    void inventoryCloseAdjustsStockToCountedQuantities() {
        UUID pid = newRetailProduct("IT-INV");
        asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "A", LocalDate.now().plusMonths(3), 4, 0, null,
                null, MovementType.OPENING, null, null)));
        var lotB = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "B", LocalDate.now().plusMonths(9), 6, 0,
                null, null, MovementType.OPENING, null, null))).batches().stream()
                .filter(b -> b.lotNumber().equals("B")).findFirst().orElseThrow();

        var campaign = asDemo(() -> inventory.create(new InventoryService.CampaignRequest("IT inventaire",
                InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
        asDemo(() -> inventory.start(campaign.id()));
        // Lot B compté précisément : 5 boîtes ; sans lot : 3 boîtes + 1 plaquette (pour le lot A attendu à 4 boîtes)
        var sent = asDemo(() -> inventory.addCounts(campaign.id(), List.of(
                new InventoryService.CountRequest(UUID.randomUUID(), pid, lotB.id(), null, 5, 0, null),
                new InventoryService.CountRequest(UUID.randomUUID(), pid, null, null, 3, 1, null))));
        assertThat(sent.accepted()).isEqualTo(2);

        var results = asDemo(() -> inventory.close(campaign.id()));
        assertThat(results.linesWithGap()).isEqualTo(2);
        // Écarts : lot B -3 unités (1 boîte), sans lot -2 unités ; coût unitaire 1000 F
        assertThat(results.totalValueDiff()).isEqualTo(-5 * 1000);

        var after = asDemo(() -> stock.productStock(pid));
        assertThat(after.totalUnits()).isEqualTo(5 * 3 + 3 * 3 + 1);
        assertThatThrownBy(() -> asDemo(() -> inventory.addCounts(campaign.id(), List.of(
                new InventoryService.CountRequest(UUID.randomUUID(), pid, null, null, 1, 0, null)))))
                .isInstanceOf(ApiException.class);
    }

    /**
     * Inventaire partiel : article compté sur un seul de ses deux lots (lot de reprise sans date + lot du BL daté).
     * Règle : un article compté prend la quantité comptée ; son lot non compté repart de zéro, avec ou sans
     * l'ancienne option otherLotsToZero (sans effet).
     */
    @Test
    void aCountedProductTakesExactlyTheCountedQuantity() {
        record Case(UUID product, UUID blLot) {
        }
        java.util.function.Function<String, Case> twoLots = code -> {
            UUID pid = newRetailProduct(code);
            asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "V1-REPRISE", null, 2, 0, null, null,
                    MovementType.OPENING, null, null)));
            UUID bl = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "BL1", LocalDate.now().plusYears(2), 1, 0,
                    null, null, MovementType.RECEIPT, null, null))).batches().stream()
                    .filter(b -> "BL1".equals(b.lotNumber())).findFirst().orElseThrow().id();
            return new Case(pid, bl);
        };
        java.util.function.BiFunction<Case, Boolean, InventoryService.ResultsResponse> countBlLotOnly = (k, whole) -> {
            var campaign = asDemo(() -> inventory.create(new InventoryService.CampaignRequest("IT lots " + whole,
                    InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
            asDemo(() -> inventory.start(campaign.id()));
            // le compteur saisit toutes les boîtes (4) sur la ligne du lot du BL et oublie la ligne de reprise
            asDemo(() -> inventory.addCounts(campaign.id(), List.of(
                    new InventoryService.CountRequest(UUID.randomUUID(), k.product(), k.blLot(), null, 4, 0, null))));
            return asDemo(() -> inventory.close(campaign.id(), new InventoryService.CloseRequest(whole)));
        };

        // sans l'option : la reprise non comptée ne vient plus en plus du comptage
        Case kept = twoLots.apply("IT-LOTS-KEEP");
        countBlLotOnly.apply(kept, false);
        var keptStock = asDemo(() -> stock.productStock(kept.product()));
        assertThat(keptStock.totalUnits()).isEqualTo(4 * 3);
        assertThat(keptStock.batches()).extracting(StockDtos.BatchResponse::lotNumber).containsExactly("BL1");
        assertThat(asDemo(() -> batchRepo.findByProductIdIn(List.of(kept.product())))).as("aucun lot créé").hasSize(2);

        // article compté en entier : le lot de reprise passe à zéro, le stock vaut le comptage
        Case zeroed = twoLots.apply("IT-LOTS-WHOLE");
        var res = countBlLotOnly.apply(zeroed, true);
        var zeroedStock = asDemo(() -> stock.productStock(zeroed.product()));
        assertThat(zeroedStock.totalUnits()).isEqualTo(4 * 3);
        assertThat(zeroedStock.batches()).filteredOn(b -> "V1-REPRISE".equals(b.lotNumber()))
                .allSatisfy(b -> assertThat(b.totalUnits()).isZero());
        // résultats : le lot du BL (+3 boîtes) et la ligne « autres lots » (-2 boîtes attendues, 0 compté)
        assertThat(res.results()).filteredOn(l -> zeroed.product().equals(l.productId()))
                .extracting(InventoryService.ResultLine::diffUnits).containsExactlyInAnyOrder(3 * 3, -2 * 3);
    }

    @Test
    void inventoryCloseDatesLotsWithTheExpiryReadOnTheBoxes() {
        // A : lot de reprise sans date (5 boîtes) ; B : sans stock ; K : lot daté (4 boîtes) ;
        // M : lot daté (2 boîtes) et lot de reprise sans date (3 boîtes)
        UUID a = newRetailProduct("IT-EXP-A");
        UUID b = newRetailProduct("IT-EXP-B");
        UUID k = newRetailProduct("IT-EXP-K");
        UUID m = newRetailProduct("IT-EXP-M");
        LocalDate kDate = LocalDate.of(2027, 9, 30);
        var ouv = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(a, "OUV", null, 5, 0, null, null,
                MovementType.OPENING, null, null))).batches().getFirst();
        var lotK = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(k, "K1", kDate, 4, 0, null, null,
                MovementType.OPENING, null, null))).batches().getFirst();
        LocalDate may27 = LocalDate.of(2027, 5, 31);
        LocalDate sep28 = LocalDate.of(2028, 9, 30);
        var lotM = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(m, "M1", may27, 2, 0, null, null,
                MovementType.OPENING, null, null))).batches().getFirst();
        var repM = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(m, "REPRISE", null, 3, 0, null, null,
                MovementType.OPENING, null, null))).batches().stream().filter(x -> "REPRISE".equals(x.lotNumber())).findFirst().orElseThrow();

        var campaign = asDemo(() -> inventory.create(new InventoryService.CampaignRequest("IT péremption",
                InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
        assertThat(campaign.defaultExpiry()).as("péremption proposée par défaut").isAfter(LocalDate.now().plusMonths(23));
        asDemo(() -> inventory.start(campaign.id()));
        LocalDate mar27 = LocalDate.of(2027, 3, 31);
        LocalDate jan28 = LocalDate.of(2028, 1, 31);
        LocalDate jun27 = LocalDate.of(2027, 6, 30);
        LocalDate dec27 = LocalDate.of(2027, 12, 31);
        asDemo(() -> inventory.addCounts(campaign.id(), List.of(
                // A : 3 boîtes de mars 2027 et 2 de janvier 2028 trouvées sur le lot sans date
                new InventoryService.CountRequest(UUID.randomUUID(), a, ouv.id(), null, 3, 0, null, mar27),
                new InventoryService.CountRequest(UUID.randomUUID(), a, ouv.id(), null, 2, 0, null, jan28),
                // B : 4 boîtes de juin 2027, sans lot (article sans stock)
                new InventoryService.CountRequest(UUID.randomUUID(), b, null, null, 4, 0, null, jun27),
                // K : 1 boîte confirme la date du lot, 3 boîtes d'une autre date
                new InventoryService.CountRequest(UUID.randomUUID(), k, lotK.id(), null, 1, 0, null, kDate),
                new InventoryService.CountRequest(UUID.randomUUID(), k, lotK.id(), null, 3, 0, null, dec27),
                // M : 2 boîtes du lot daté, 1 boîte d'une autre date (le lot sans date, non compté, la prend)
                new InventoryService.CountRequest(UUID.randomUUID(), m, lotM.id(), null, 2, 0, null, may27),
                new InventoryService.CountRequest(UUID.randomUUID(), m, lotM.id(), null, 1, 0, null, sep28))));
        assertThatThrownBy(() -> asDemo(() -> inventory.addCounts(campaign.id(), List.of(new InventoryService.CountRequest(
                UUID.randomUUID(), a, null, null, 1, 0, null, LocalDate.of(227, 1, 1)))))).isInstanceOf(ApiException.class);

        var res = asDemo(() -> inventory.close(campaign.id()));

        // pas de nouveau lot : les boîtes de janvier 2028 restent sur le lot, qui garde la date la plus proche
        var lotsA = asDemo(() -> stock.productStock(a)).batches();
        assertThat(lotsA).extracting(StockDtos.BatchResponse::lotNumber, StockDtos.BatchResponse::expiryDate,
                StockDtos.BatchResponse::sealedBoxes).containsExactly(org.assertj.core.groups.Tuple.tuple("OUV", mar27, 5));
        var lotsB = asDemo(() -> stock.productStock(b)).batches();
        assertThat(lotsB).extracting(StockDtos.BatchResponse::expiryDate, StockDtos.BatchResponse::sealedBoxes)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(jun27, 4));
        var lotsK = asDemo(() -> stock.productStock(k)).batches();
        assertThat(lotsK).extracting(StockDtos.BatchResponse::lotNumber, StockDtos.BatchResponse::expiryDate,
                StockDtos.BatchResponse::sealedBoxes).containsExactly(org.assertj.core.groups.Tuple.tuple("K1", kDate, 4));
        assertThat(asDemo(() -> batchRepo.findByProductIdIn(List.of(a, k)))).as("aucun lot créé pour A et K").hasSize(2);
        // M : le lot sans date reçoit la boîte de septembre 2028 (et prend sa date) ; stock = comptage (3 boîtes)
        var lotsM = asDemo(() -> stock.productStock(m)).batches();
        assertThat(lotsM).extracting(StockDtos.BatchResponse::id, StockDtos.BatchResponse::expiryDate,
                StockDtos.BatchResponse::sealedBoxes).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(lotM.id(), may27, 2), org.assertj.core.groups.Tuple.tuple(repM.id(), sep28, 1));
        // valeur : A et K sans écart, B +4 boîtes, M -2 boîtes ; boîte à 3 000 F
        assertThat(res.totalValueDiff()).isEqualTo((4 - 2) * 3000);
        var after = asDemo(() -> inventory.listCounts(campaign.id(), org.springframework.data.domain.PageRequest.of(0, 50)));
        assertThat(after.content()).filteredOn(l -> sep28.equals(l.expiryDate())).singleElement()
                .matches(l -> repM.id().equals(l.batchId()), "comptage rattaché au lot de sa date");
    }

    /** Garde-fou : un article compté deux fois (même lot, même quantité) bloque la validation jusqu'au retrait du doublon. */
    @Test
    void duplicateCountsBlockTheValidationUntilRemovedOrConfirmed() {
        UUID pid = newRetailProduct("IT-DUP");
        UUID other = newRetailProduct("IT-DUP-2");
        var lot = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "D1", LocalDate.now().plusYears(1), 2, 0, null,
                null, MovementType.OPENING, null, null))).batches().getFirst();
        var campaign = asDemo(() -> inventory.create(new InventoryService.CampaignRequest("IT doublons",
                InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
        asDemo(() -> inventory.start(campaign.id()));
        // la même personne compte deux fois les 2 mêmes boîtes ; un autre article : 1 boîte puis 3 au même rayon
        asDemo(() -> inventory.addCounts(campaign.id(), List.of(
                new InventoryService.CountRequest(UUID.randomUUID(), pid, lot.id(), null, 2, 0, null),
                new InventoryService.CountRequest(UUID.randomUUID(), pid, lot.id(), null, 2, 0, null),
                new InventoryService.CountRequest(UUID.randomUUID(), other, null, null, 1, 0, null),
                new InventoryService.CountRequest(UUID.randomUUID(), other, null, null, 3, 0, null))));
        var dups = asDemo(() -> inventory.duplicates(campaign.id()));
        assertThat(dups).extracting(InventoryService.DuplicateGroup::kind, InventoryService.DuplicateGroup::productId)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(InventoryService.DUP_EXACT, pid),
                        org.assertj.core.groups.Tuple.tuple(InventoryService.DUP_SAME_PLACE, other));
        assertThatThrownBy(() -> asDemo(() -> inventory.close(campaign.id())))
                .isInstanceOf(ApiException.class).hasMessageContaining("compté(s) plusieurs fois");

        // le doublon est retiré (on garde la première saisie) ; l'autre article est confirmé (deux emplacements)
        var exact = dups.stream().filter(g -> InventoryService.DUP_EXACT.equals(g.kind())).findFirst().orElseThrow();
        asDemo(() -> {
            inventory.removeCount(campaign.id(), exact.counts().getLast().id());
            return null;
        });
        assertThat(asDemo(() -> inventory.duplicates(campaign.id()))).singleElement()
                .extracting(InventoryService.DuplicateGroup::kind).isEqualTo(InventoryService.DUP_SAME_PLACE);
        asDemo(() -> inventory.close(campaign.id(), new InventoryService.CloseRequest(null, true)));
        assertThat(asDemo(() -> stock.productStock(pid)).totalUnits()).isEqualTo(2 * 3);
        assertThat(asDemo(() -> stock.productStock(other)).totalUnits()).isEqualTo((1 + 3) * 3);
    }

    /** Boîte vendue au détail : ouvrir une boîte retire une boîte et l'entame ; une seconde attend la fin de la première. */
    @Test
    void anotherBoxIsOpenedOnlyOnceTheOpenedOneIsFinished() {
        UUID pid = newRetailProduct("IT-DECOND");
        var soon = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "S", LocalDate.now().plusMonths(4), 2, 0, null,
                null, MovementType.RECEIPT, null, null))).batches().getFirst();
        var late = asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "L", LocalDate.now().plusYears(2), 3, 0, null,
                null, MovementType.RECEIPT, null, null))).batches().stream().filter(b -> "L".equals(b.lotNumber())).findFirst().orElseThrow();
        // la pharmacie ouvre une boîte du lot L : 1 boîte de moins, 3 plaquettes au détail
        var opened = asDemo(() -> stock.decondition(new StockDtos.DeconditionRequest(late.id(), 1)));
        var l = opened.batches().stream().filter(b -> b.id().equals(late.id())).findFirst().orElseThrow();
        assertThat(l.sealedBoxes()).isEqualTo(2);
        assertThat(l.looseUnits()).isEqualTo(3);
        // seconde boîte alors que la première n'est pas finie : alerte, sauf confirmation
        assertThatThrownBy(() -> asDemo(() -> stock.decondition(new StockDtos.DeconditionRequest(soon.id(), 1))))
                .isInstanceOf(ApiException.class).hasMessageContaining("boîte entamée");
        // une vente au détail finit la boîte entamée (lot L) avant d'en ouvrir une du lot S, pourtant plus proche
        var sold = asDemo(() -> stock.adjust(new StockDtos.AdjustmentRequest(pid, null, 0, -2, "DAMAGED", null)));
        assertThat(sold.batches()).filteredOn(b -> b.id().equals(soon.id())).singleElement()
                .matches(b -> b.sealedBoxes() == 2 && b.looseUnits() == 0, "lot S intact");
        assertThat(sold.batches()).filteredOn(b -> b.id().equals(late.id())).singleElement()
                .matches(b -> b.looseUnits() == 1, "1 plaquette restante");
        var forced = asDemo(() -> stock.decondition(new StockDtos.DeconditionRequest(soon.id(), 1, true)));
        assertThat(forced.totalUnits()).isEqualTo(5 * 3 - 2);
    }

    @Test
    void retailRequiresUnitsPerBoxAndRetailPrice() {
        assertThatThrownBy(() -> asDemo(() -> catalog.create(new CatalogDtos.ProductRequest("Sans prix détail", null,
                null, null, null, null, null, null, null, null, null, null, null, null, 100L, 200L, true, 10, null,
                null, null, null, null, null, null, null)))).isInstanceOf(ApiException.class)
                .hasMessageContaining("prix de détail");
    }
}
