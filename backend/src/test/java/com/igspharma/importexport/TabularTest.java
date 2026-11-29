package com.igspharma.importexport;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TabularTest {

    @Test
    void headersAreNormalized() {
        assertThat(Tabular.normalize(" Prix d'achat (Boîte) ")).isEqualTo("prix_d_achat_boite");
        assertThat(Tabular.normalize("Date de péremption")).isEqualTo("date_de_peremption");
    }

    @Test
    void readsSemicolonCsvInUtf8() {
        String csv = "Nom;Prix vente;Péremption\nDoliprane 1000;1 600;31/01/2028\n";
        List<Map<String, String>> rows = Tabular.read(csv.getBytes(StandardCharsets.UTF_8), "a.csv");
        assertThat(rows).hasSize(1);
        RowReader r = new RowReader(rows.getFirst());
        assertThat(r.text("nom")).isEqualTo("Doliprane 1000");
        assertThat(r.amount("prix", "prix_vente")).isEqualTo(1600L);
        assertThat(r.date("péremption", "peremption")).isEqualTo(LocalDate.of(2028, 1, 31));
    }

    @Test
    void readsCommaCsvInWindows1252() {
        String csv = "nom,forme\nSérum,Unidose\n";
        List<Map<String, String>> rows = Tabular.read(csv.getBytes(Charset.forName("windows-1252")), "b.csv");
        assertThat(new RowReader(rows.getFirst()).text("nom")).isEqualTo("Sérum");
    }

    @Test
    void readsXlsx() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("x");
            var h = sheet.createRow(0);
            h.createCell(0).setCellValue("Code");
            h.createCell(1).setCellValue("Boîtes");
            var r = sheet.createRow(1);
            r.createCell(0).setCellValue("DOL1000");
            r.createCell(1).setCellValue(16);
            wb.write(out);
        }
        List<Map<String, String>> rows = Tabular.read(out.toByteArray(), "c.xlsx");
        RowReader rr = new RowReader(rows.getFirst());
        assertThat(rr.text("code")).isEqualTo("DOL1000");
        assertThat(rr.integer("boîtes", "boites")).isEqualTo(16);
    }

    @Test
    void monthYearExpiryMeansEndOfMonth() {
        RowReader r = new RowReader(Map.of("peremption", "02/2028"));
        assertThat(r.date("péremption", "peremption")).isEqualTo(LocalDate.of(2028, 2, 29));
    }

    @Test
    void invalidValuesAreReportedWithTheColumn() {
        RowReader r = new RowReader(Map.of("prix_achat", "abc", "tableau", "Z"));
        assertThatThrownBy(() -> r.amount("prix d'achat", "prix_achat"))
                .isInstanceOf(RowReader.RowException.class).hasMessageContaining("abc");
        assertThatThrownBy(() -> ImportProcessor.parseSchedule("Z"))
                .isInstanceOf(RowReader.RowException.class).hasMessageContaining("Tableau inconnu");
        assertThat(ImportProcessor.parseSchedule("A ( LISTE I )").name()).isEqualTo("A");
        assertThat(ImportProcessor.parseSchedule("C ( LISTE II )").name()).isEqualTo("C");
    }

    @Test
    void unsupportedFormatIsRefused() {
        assertThatThrownBy(() -> Tabular.detect("catalogue.pdf")).hasMessageContaining("CSV ou Excel");
    }
}
