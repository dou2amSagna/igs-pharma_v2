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

    @Test
    void retailRequiresUnitsPerBoxAndRetailPrice() {
        assertThatThrownBy(() -> asDemo(() -> catalog.create(new CatalogDtos.ProductRequest("Sans prix détail", null,
                null, null, null, null, null, null, null, null, null, null, null, null, 100L, 200L, true, 10, null,
                null, null, null, null, null, null, null)))).isInstanceOf(ApiException.class)
                .hasMessageContaining("prix de détail");
    }
}
