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
        int classified = 0;
        for (Map<String, String> row : rows) {
            RowReader r = new RowReader(row);
            // Articles repris d'une pharmacie : rayon de base seulement si le libellé de sa rubrique correspond
            String shelf = r.text("categorie");
            if (shelf != null) {
                assertThat(shelf).matches("R([1-9]|1[0-9]|2[0-2])");
                classified++;
            }
            ImportProcessor.parseSchedule(r.text("tableau"));
            assertThat(r.text("tva")).isIn("oui", "non");
        }
        assertThat(classified).isGreaterThan(rows.size() * 3 / 4);
    }

    @Test
    void barcodesAndWholesalerCodesAreUniqueAndFamiliesKnown() {
        Set<String> families = Set.of("MEDICAMENT", "PARAPHARMACIE", "PANSEMENT", "ACCESSOIRE", "ORTHOPEDIE", "DENTAIRE",
                "VETERINAIRE", "NUTRITION", "EDULCORANT");
        Map<String, Set<String>> seen = new java.util.HashMap<>();
        int scan = 0;
        int wholesaler = 0;
        for (Map<String, String> row : rows) {
            RowReader r = new RowReader(row);
            String family = r.text("famille_produit");
            if (family != null) {
                assertThat(families).contains(family);
            }
            for (String col : List.of("ean", "cip", "code_fournisseur_sodipharm", "code_fournisseur_ubipharm",
                    "code_fournisseur_laborex", "code_fournisseur_duopharm")) {
                for (String code : r.list(col)) {
                    assertThat(seen.computeIfAbsent(col, k -> new HashSet<>()).add(code))
                            .as("code %s en double dans %s", code, col).isTrue();
                    if (col.startsWith("code_fournisseur_")) {
                        wholesaler++;
                    } else {
                        scan++;
                        assertThat(code).matches("[0-9]{7,14}");
                    }
                }
            }
        }
        assertThat(scan).as("codes-barres / CIP").isGreaterThan(5000);
        assertThat(wholesaler).as("codes grossistes").isGreaterThan(5000);
        // Un même CIP peut être le code de deux grossistes
        Map<String, String> aldactone = rows.stream()
                .filter(m -> "ALDACTONE CPR 50MG B/20".equals(new RowReader(m).text("designation"))).findFirst().orElseThrow();
        RowReader a = new RowReader(aldactone);
        assertThat(a.list("code_fournisseur_sodipharm")).contains("3272503");
        assertThat(a.list("code_fournisseur_ubipharm")).contains("3272503");
        assertThat(a.text("famille_produit")).isEqualTo("MEDICAMENT");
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
