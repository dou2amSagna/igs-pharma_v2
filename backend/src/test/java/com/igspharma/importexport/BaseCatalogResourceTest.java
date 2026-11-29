package com.igspharma.importexport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Contrôle du catalogue de base livré avec l'application (export IGS v1 converti). */
class BaseCatalogResourceTest {

    private static List<Map<String, String>> rows;

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = new ClassPathResource(ReferenceCatalogSeeder.RESOURCE).getInputStream()) {
            rows = Tabular.read(in.readAllBytes(), "catalogue-base.csv");
        }
    }

    @Test
    void containsTheV1CatalogWithoutDuplicates() {
        assertThat(rows).hasSizeGreaterThan(6000);
        Set<String> names = new HashSet<>();
        for (Map<String, String> row : rows) {
            RowReader r = new RowReader(row);
            String designation = r.text("designation");
            assertThat(designation).isNotBlank();
            assertThat(names.add(designation.toUpperCase())).as("doublon %s", designation).isTrue();
            // Double encodage de la v1 réparé
            assertThat(designation).doesNotContain("Ã", "Â");
        }
    }

    @Test
    void everyRowUsesABaseShelfAndAKnownSchedule() {
        for (Map<String, String> row : rows) {
            RowReader r = new RowReader(row);
            assertThat(r.text("categorie")).matches("R([1-9]|1[0-9]|2[0-2])");
            ImportProcessor.parseSchedule(r.text("tableau"));
            assertThat(r.text("tva")).isIn("oui", "non");
        }
    }

    @Test
    void retailUnitsComeFromV1ChArticles() {
        RowReader aspirin = rows.stream().map(RowReader::new)
                .filter(r -> "aspirine cp 500MG b/1000".equals(r.text("designation"))).findFirst().orElseThrow();
        assertThat(aspirin.integer("upb", "unites_par_boite")).isEqualTo(100);
        assertThat(aspirin.amount("ppd", "prix_public_detail")).isEqualTo(120L);
        assertThat(aspirin.amount("pp", "prix_public")).isEqualTo(12008L);
        assertThat(aspirin.amount("pa", "prix_achat")).isEqualTo(8577L);
        assertThat(aspirin.text("tableau")).isEqualTo("C");
        // Les articles CH fusionnés n'apparaissent plus comme fiches séparées
        assertThat(rows.stream().map(RowReader::new)
                .filter(r -> "ASPIRINE CP 500MG B/1000 IB".equalsIgnoreCase(r.text("designation")))).isEmpty();
    }

    @Test
    void formDosageAndPackagingAreReadFromTheDesignation() {
        RowReader r = rows.stream().map(RowReader::new)
                .filter(x -> "ACTINAC PLUS cp 100MG/500MG B/10".equals(x.text("designation"))).findFirst().orElseThrow();
        assertThat(r.text("forme")).isEqualTo("Comprimé");
        assertThat(r.text("dosage")).isEqualTo("100 MG/500 MG");
        assertThat(r.text("conditionnement")).isEqualTo("B/10");
    }
}
