package com.igspharma.stock;

import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.stock.domain.FefoAllocator;
import com.igspharma.stock.domain.FefoAllocator.Allocation;
import com.igspharma.stock.domain.FefoAllocator.BatchState;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FefoAllocatorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);
    private final UUID late = UUID.randomUUID();
    private final UUID soon = UUID.randomUUID();
    private final UUID expired = UUID.randomUUID();
    private final UUID noDate = UUID.randomUUID();

    private List<BatchState> batches() {
        return List.of(
                new BatchState(late, TODAY.plusMonths(12), 5, 0),
                new BatchState(expired, TODAY.minusDays(1), 10, 0),
                new BatchState(noDate, null, 3, 0),
                new BatchState(soon, TODAY.plusDays(30), 2, 3));
    }

    @Test
    void boxesAreTakenFromTheBatchExpiringFirst() {
        List<Allocation> a = FefoAllocator.allocate(batches(), SaleMode.BOX, 4, 8, TODAY);
        assertThat(a).extracting(Allocation::batchId).containsExactly(soon, late);
        assertThat(a.get(0).boxesTaken()).isEqualTo(2);
        assertThat(a.get(1).boxesTaken()).isEqualTo(2);
    }

    @Test
    void expiredBatchesAreNeverAllocated() {
        List<Allocation> a = FefoAllocator.allocate(batches(), SaleMode.BOX, 10, 8, TODAY);
        assertThat(a).extracting(Allocation::batchId).doesNotContain(expired).containsExactly(soon, late, noDate);
    }

    @Test
    void retailUsesLooseUnitsFirstThenOpensBoxes() {
        List<Allocation> a = FefoAllocator.allocate(batches(), SaleMode.UNIT, 5, 8, TODAY);
        assertThat(a).hasSize(1);
        Allocation first = a.getFirst();
        assertThat(first.batchId()).isEqualTo(soon);
        assertThat(first.unitsTaken()).isEqualTo(5);
        assertThat(first.boxesOpened()).isEqualTo(1); // 3 unités en vrac + 1 boîte ouverte
    }

    @Test
    void retailSpansSeveralBatches() {
        // lot « soon » : 3 + 2×8 = 19 unités ; il en faut 21
        List<Allocation> a = FefoAllocator.allocate(batches(), SaleMode.UNIT, 21, 8, TODAY);
        assertThat(a).extracting(Allocation::batchId).containsExactly(soon, late);
        assertThat(a.get(0).unitsTaken()).isEqualTo(19);
        assertThat(a.get(0).boxesOpened()).isEqualTo(2);
        assertThat(a.get(1).unitsTaken()).isEqualTo(2);
        assertThat(a.get(1).boxesOpened()).isEqualTo(1);
    }

    @Test
    void retailFinishesTheOpenedBoxBeforeOpeningAnother() {
        // lot proche sans boîte entamée, lot lointain avec une boîte entamée de 3 unités
        List<BatchState> b = List.of(new BatchState(soon, TODAY.plusDays(30), 2, 0), new BatchState(late, TODAY.plusMonths(12), 5, 3));
        List<Allocation> a = FefoAllocator.allocate(b, SaleMode.UNIT, 2, 8, TODAY);
        assertThat(a).singleElement().matches(x -> x.batchId().equals(late) && x.boxesOpened() == 0 && x.unitsTaken() == 2);
        // plus que la boîte entamée : on la finit, puis on ouvre une boîte du lot le plus proche
        List<Allocation> more = FefoAllocator.allocate(b, SaleMode.UNIT, 5, 8, TODAY);
        assertThat(more).extracting(Allocation::batchId, Allocation::boxesOpened, Allocation::unitsTaken)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(soon, 1, 2), org.assertj.core.groups.Tuple.tuple(late, 0, 3));
    }

    @Test
    void insufficientStockIsRefused() {
        assertThatThrownBy(() -> FefoAllocator.allocate(batches(), SaleMode.BOX, 11, 8, TODAY))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.STOCK_INSUFFICIENT);
    }

    @Test
    void onlyExpiredStockIsReportedAsExpired() {
        List<BatchState> onlyExpired = List.of(new BatchState(expired, TODAY.minusDays(3), 4, 0));
        assertThatThrownBy(() -> FefoAllocator.allocate(onlyExpired, SaleMode.BOX, 1, 1, TODAY))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.BATCH_EXPIRED);
    }

    @Test
    void retailIsRefusedWhenProductIsNotSoldByUnit() {
        assertThatThrownBy(() -> FefoAllocator.allocate(batches(), SaleMode.UNIT, 1, 1, TODAY))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.RETAIL_NOT_ENABLED);
    }
}
