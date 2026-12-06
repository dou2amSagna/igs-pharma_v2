package com.igspharma.report;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Formats des exports (CSV ouvert dans Excel en français) et cohérence de l'archive complète. */
class ReportFormattingTest {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    @Test
    void fullExportValuesAreReadableInFrenchExcel() {
        assertThat(FullExportService.format(null, DAKAR)).isEqualTo("");
        assertThat(FullExportService.format(Boolean.TRUE, DAKAR)).isEqualTo("oui");
        assertThat(FullExportService.format(new BigDecimal("18.00"), DAKAR)).as("décimale avec une virgule").isEqualTo("18");
        assertThat(FullExportService.format(new BigDecimal("12.50"), DAKAR)).isEqualTo("12,5");
        assertThat(FullExportService.format(Date.valueOf(LocalDate.of(2026, 12, 5)), DAKAR)).isEqualTo("05/12/2026");
        assertThat(FullExportService.format(Timestamp.from(Instant.parse("2026-12-05T23:20:47Z")), DAKAR)).isEqualTo("05/12/2026 23:20");
        assertThat(FullExportService.format(42L, DAKAR)).isEqualTo("42");
    }

    @Test
    void everyArchiveFileIsDescribedAndHasHeaders() {
        Set<String> names = new HashSet<>();
        for (FullExportService.Part p : FullExportService.PARTS) {
            assertThat(names.add(p.file())).as("nom unique : " + p.file()).isTrue();
            assertThat(p.file()).endsWith(".csv");
            assertThat(p.description()).isNotBlank();
            assertThat(FullExportService.headersOf(p.sql())).as("en-têtes de " + p.file()).isNotEmpty().doesNotHaveDuplicates();
            assertThat(p.sql().toLowerCase()).as("aucun secret exporté : " + p.file())
                    .doesNotContain("password", "pin_hash", "token", "totp", "secret");
        }
        assertThat(names).contains("catalogue.csv", "stock.csv", "ventes.csv", "ventes-lignes.csv", "factures-fournisseurs.csv",
                "caisses.csv", "journal.csv", "pointages.csv", "inventaires-comptages.csv");
    }

    @Test
    void reportCellsAndPercentages() {
        assertThat(ReportService.cell(LocalDate.of(2026, 1, 2), "date", DAKAR)).isEqualTo("02/01/2026");
        assertThat(ReportService.cell(Instant.parse("2026-01-02T08:30:00Z"), "datetime", DAKAR)).isEqualTo("02/01/2026 08:30");
        assertThat(ReportService.cell(null, "money", DAKAR)).isEqualTo("");
        assertThat(ReportService.cell(Boolean.FALSE, "text", DAKAR)).isEqualTo("non");
        assertThat(ReportService.pct(1, 3)).isEqualByComparingTo("33.3");
        assertThat(ReportService.pct(5, 0)).isEqualByComparingTo("0");
        assertThat(ReportService.num(new BigDecimal("2.6"))).isEqualTo(3);
        assertThat(ReportService.num(null)).isZero();
    }
}
