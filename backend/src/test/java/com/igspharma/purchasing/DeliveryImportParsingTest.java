package com.igspharma.purchasing;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Lecture des BL sans profil : nombres et dates à la française, lignes de PDF aux colonnes décalées, en-tête. */
class DeliveryImportParsingTest {

    @Test
    void numbersAndDates() {
        assertThat(DeliveryImportService.parseNum("1 450")).isEqualTo(1450);
        assertThat(DeliveryImportService.parseNum("1.450,50")).isEqualTo(1450.5);
        assertThat(DeliveryImportService.parseNum("12 600 F")).isEqualTo(12600);
        assertThat(DeliveryImportService.parseDate("11/2028")).isEqualTo(LocalDate.of(2028, 11, 30));
        assertThat(DeliveryImportService.parseDate("31/12/27")).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(DeliveryImportService.parseDate("2028-03")).isEqualTo(LocalDate.of(2028, 3, 31));
    }

    @Test
    void productTakenByNameOnlyWhenAllItsWordsAreOnTheLine() {
        assertThat(covers("DOLIPRANE 1000MG CPR B/8", "Doliprane 1000 mg cp B/8")).isTrue();
        assertThat(covers("AMOXI 500MG GELULES B/12", "Amoxicilline 500 mg gél B/12")).isTrue();
        assertThat(covers("SERUM PHYSIO 5ML B20", "Sérum physiologique 5 ml B/20 0,9 %")).isTrue();
        // autre produit au nom proche : reste une suggestion
        assertThat(covers("SIROP TOUX ADULTE 125ML", "Sirop toux enfant 125 ml 2 %")).isFalse();
        // autre conditionnement (B/16 au lieu de B/8) ou conditionnement absent du BL
        assertThat(covers("DOLIPRANE 1000MG CPR B/8", "Doliprane 1000 mg cp B/16")).isFalse();
    }

    private static boolean covers(String line, String product) {
        return DeliveryImportService.covers(DeliveryImportService.tokens(line), DeliveryImportService.tokens(product));
    }

    @Test
    void pdfTextWithShiftedColumnsAndTotals() {
        String text = """
                LABOREX SENEGAL - Avenue Faidherbe Dakar
                BON DE LIVRAISON N° BL-2026-4471
                Date : 28/11/2026
                Code        Designation                     Qte    PU HT     Montant
                3400936094931   DOLIPRANE 1000MG CPR B/8   10   1150   11500
                EFFERALGAN 500MG CP EFF B/16   5   1080   5400
                SMECTA SACH B/30   4   2950   11800
                TOTAL HT   28700
                """;
        var lines = DeliveryImportService.parseText(text);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).code()).isEqualTo("3400936094931");
        assertThat(lines.get(1).name()).startsWith("EFFERALGAN");
        assertThat(lines.get(1).qty()).isEqualTo(5);
        assertThat(lines.get(1).price()).isEqualTo(1080);
        var head = DeliveryImportService.headOf(text);
        assertThat(head.invoiceNo()).isEqualTo("BL-2026-4471");
        assertThat(head.date()).isEqualTo(LocalDate.of(2026, 11, 28));
        assertThat(head.supplierGuess()).isEqualTo("LABOREX SENEGAL");
    }

    @Test
    void spreadsheetHeadersAreRecognised() {
        Map<String, Integer> map = DeliveryImportService.mapHeader(List.of("Code CIP", "Désignation", "Qté", "PU HT", "Lot", "Péremption"));
        assertThat(map).containsEntry("code", 0).containsEntry("name", 1).containsEntry("qty", 2).containsEntry("price", 3)
                .containsEntry("lot", 4).containsEntry("expiry", 5);
        var line = DeliveryImportService.lineFrom(List.of("", "SPASFON CP 80MG B/30", "6", "1 540", "SP77", "03/2028"), map);
        assertThat(line).isNotNull();
        assertThat(line.qty()).isEqualTo(6);
        assertThat(line.price()).isEqualTo(1540);
        assertThat(line.expiry()).isEqualTo(LocalDate.of(2028, 3, 31));
        assertThat(DeliveryImportService.lineFrom(List.of("", "TOTAL", "", "23040", "", ""), map)).isNull();
    }

    @Test
    void namesWithDosageMatch() {
        double same = DeliveryImportService.similarity(DeliveryImportService.tokens("DOLIPRANE 1000MG CPR B/8"),
                DeliveryImportService.tokens("Doliprane 1000 mg cp B/8"), "doliprane");
        double otherDose = DeliveryImportService.similarity(DeliveryImportService.tokens("DOLIPRANE 500MG CPR B/16"),
                DeliveryImportService.tokens("Doliprane 1000 mg cp B/8"), "doliprane");
        assertThat(same).isGreaterThan(0.8);
        assertThat(otherDose).isLessThan(same);
    }
}
