package com.igspharma.purchasing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.purchasing.domain.ExchangeConfig;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Profils d'échange version 2 de SODIPHARM, UBIPHARM et DUOPHARM (migration V44) sur des extraits des fichiers réels
 * de leurs extranets (test/resources/exchange-samples, identité de la pharmacie retirée).
 */
class ExchangeProfilesV2Test {

    static final Map<String, ExchangeConfig> PROFILES = new LinkedHashMap<>();

    @BeforeAll
    static void load() throws IOException {
        String sql;
        try (InputStream in = ExchangeProfilesV2Test.class.getResourceAsStream(
                "/db/migration/V44__supplier_exchange_formats.sql")) {
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        // profils entre $FOURNISSEUR$ … $FOURNISSEUR$ ; propriété inconnue = erreur (faute de frappe dans le JSON)
        Matcher m = Pattern.compile("\\$([A-Z]+)\\$(.*?)\\$\\1\\$", Pattern.DOTALL).matcher(sql);
        ObjectMapper json = new ObjectMapper();
        while (m.find()) {
            PROFILES.put(m.group(1), json.readValue(m.group(2), ExchangeConfig.class));
        }
    }

    static byte[] sample(String name) throws IOException {
        try (InputStream in = ExchangeProfilesV2Test.class.getResourceAsStream("/exchange-samples/" + name)) {
            return in.readAllBytes();
        }
    }

    static ExchangeFormats.ParsedDelivery read(String supplier, String name) throws IOException {
        return ExchangeFormats.read(PROFILES.get(supplier), source(name)).orElseThrow();
    }

    /** Fichier tel que déposé ; les « .txt » de PDF sont le texte extrait par PDFBox. */
    static ExchangeFormats.Source source(String name) throws IOException {
        byte[] bytes = sample(name);
        return name.endsWith("-bl.txt") || name.endsWith("-facture.txt")
                ? ExchangeFormats.Source.ofPdfText(new String(bytes, StandardCharsets.UTF_8))
                : new ExchangeFormats.Source(bytes, name);
    }

    static ExchangeFormats.ParsedLine line(ExchangeFormats.ParsedDelivery d, String code) {
        return d.lines().stream().filter(l -> code.equals(l.code())).findFirst().orElseThrow();
    }

    @Test
    void theThreeProfilesAreValid() {
        assertThat(PROFILES).containsOnlyKeys("SODIPHARM", "UBIPHARM", "DUOPHARM");
        PROFILES.values().forEach(ExchangeFormats::validate);
    }

    @Test
    void eachSampleIsRecognizedByItsSupplierOnly() throws IOException {
        Map<String, String> owners = Map.of("sodipharm-facture-9col.csv", "SODIPHARM", "sodipharm-bl.txt", "SODIPHARM",
                "sodipharm-facture.txt", "SODIPHARM", "ubipharm-blv.csv", "UBIPHARM", "ubipharm-blv.txt", "UBIPHARM",
                "ubipharm-commande.csv", "UBIPHARM", "duopharm-bl.csv", "DUOPHARM", "duopharm-bl.txt", "DUOPHARM");
        for (var e : owners.entrySet()) {
            ExchangeFormats.Source src = source(e.getKey());
            List<String> by = PROFILES.entrySet().stream().filter(p -> ExchangeFormats.recognizes(p.getValue(), src))
                    .map(Map.Entry::getKey).toList();
            assertThat(by).as(e.getKey()).containsExactly(e.getValue());
        }
    }

    // ------------------------------------------------------------------ BC

    @Test
    void ordersAreTwoColumnFilesWithoutHeader() {
        var rows = List.of(new ExchangeFormats.OrderRow("2471272", "PRENATAL+DHA", 2, 5165),
                new ExchangeFormats.OrderRow("3480986", "DOLIPRANE SUP", 3, 762));
        LocalDate day = LocalDate.of(2026, 12, 16);
        assertThat(new String(ExchangeFormats.orderCsv(PROFILES.get("SODIPHARM").order(), rows, null, "BC-1", day),
                StandardCharsets.UTF_8)).isEqualTo("2471272;2;\n3480986;3;\n");
        assertThat(new String(ExchangeFormats.orderCsv(PROFILES.get("UBIPHARM").order(), rows, null, "BC-1", day),
                StandardCharsets.UTF_8)).isEqualTo("2471272;2\r\n3480986;3\r\n");
        assertThat(ExchangeFormats.orderCodeTypes(PROFILES.get("SODIPHARM").order())).extracting(Enum::name)
                .containsExactly("SUPPLIER", "CIP", "EAN");
    }

    // ------------------------------------------------------------ SODIPHARM

    @Test
    void sodipharmInvoiceCsvWithoutHeader() throws IOException {
        var d = read("SODIPHARM", "sodipharm-facture-9col.csv");
        assertThat(d.format()).isEqualTo("Facture CSV (export 9 colonnes)");
        assertThat(d.reference()).isEqualTo("R30410237");
        assertThat(d.lines()).hasSize(4);
        var prenatal = line(d, "2471272");
        assertThat(prenatal.label()).isEqualTo("PRENATAL+DHA DENK BT30+30");
        assertThat(prenatal.quantity()).isEqualTo(2);
        assertThat(prenatal.unitPrice()).isEqualTo(5165);
        assertThat(prenatal.publicPrice()).isEqualTo(7764);
        assertThat(prenatal.vatRate()).isEqualByComparingTo(new BigDecimal("18"));
        assertThat(line(d, "2473271").unitPrice()).isEqualTo(1196);
        assertThat(line(d, "3518646672354").quantity()).isEqualTo(1);
    }

    @Test
    void sodipharmDeliveryNotePdf() throws IOException {
        var d = read("SODIPHARM", "sodipharm-bl.txt");
        assertThat(d.format()).isEqualTo("Bordereau de livraison PDF");
        assertThat(d.reference()).isEqualTo("035941161");
        assertThat(d.date()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(d.lines()).extracting(ExchangeFormats.ParsedLine::code)
                .containsExactly("3480986", "2471272", "3518646672354", "8381668", "3034844", "3264550", "8419046");
        // désignation commençant par un nombre : pas prise pour la quantité
        assertThat(line(d, "3264550").label()).isEqualTo("TOCO 500 CAPS BT30");
        assertThat(line(d, "3264550").quantity()).isEqualTo(3);
        var doliprane = line(d, "3480986");
        assertThat(doliprane.label()).isEqualTo("DOLIPRANE SUP 200MG EN   BT10");
        assertThat(doliprane.quantity()).isEqualTo(3);
        assertThat(doliprane.orderedQuantity()).isEqualTo(3);
        assertThat(doliprane.unitPrice()).isEqualTo(762);
        assertThat(doliprane.publicPrice()).isEqualTo(1072);
        var prenatal = line(d, "2471272");
        assertThat(prenatal.vatRate()).isEqualByComparingTo(new BigDecimal("18"));
        assertThat(prenatal.unitPrice()).isEqualTo(5165);
        assertThat(prenatal.publicPrice()).isNull();
        assertThat(line(d, "8381668").quantity()).isEqualTo(12);
        assertThat(line(d, "3034844").publicPrice()).isEqualTo(1931);
        // manquant : commandé 2, livré 0
        var missing = line(d, "8419046");
        assertThat(missing.quantity()).isZero();
        assertThat(missing.orderedQuantity()).isEqualTo(2);
        assertThat(missing.label()).isEqualTo("CARVEDI DENK CPR 6MG25 BT30");
    }

    @Test
    void sodipharmInvoicePdf() throws IOException {
        var d = read("SODIPHARM", "sodipharm-facture.txt");
        assertThat(d.format()).isEqualTo("Facture PDF");
        assertThat(d.reference()).isEqualTo("R30404819");
        assertThat(d.date()).isEqualTo(LocalDate.of(2026, 11, 27));
        assertThat(d.lines()).hasSize(5);
        var aida = line(d, "6384958");
        assertThat(aida.quantity()).isEqualTo(1);
        assertThat(aida.unitPrice()).isEqualTo(2879);
        assertThat(aida.vatRate()).isEqualByComparingTo(new BigDecimal("18"));
        var azithro = line(d, "8411197");
        assertThat(azithro.quantity()).isEqualTo(3);
        assertThat(azithro.unitPrice()).isEqualTo(2124);
        assertThat(azithro.publicPrice()).isEqualTo(3029);
        var lotaridex = line(d, "2473271"); // remise 0,04 %
        assertThat(lotaridex.quantity()).isEqualTo(2);
        assertThat(lotaridex.unitPrice()).isEqualTo(1196);
        assertThat(lotaridex.publicPrice()).isEqualTo(1683);
        assertThat(line(d, "3412447").label()).isEqualTo("CELESTENE CPR 2MG  SECA BT20");
        assertThat(line(d, "3412447").quantity()).isEqualTo(6);
        assertThat(line(d, "3337875586269").label()).isEqualTo("CICAPLAST B5 GEL REPARAT  40ML");
    }

    // ------------------------------------------------------------- UBIPHARM

    @Test
    void ubipharmValuedDeliveryCsv() throws IOException {
        assertUbipharmBlv(read("UBIPHARM", "ubipharm-blv.csv"));
    }

    @Test
    void ubipharmValuedDeliveryExcel() throws IOException {
        // même BL valorisé, exporté en Excel par l'extranet
        String csv = new String(sample("ubipharm-blv.csv"), Charset.forName("windows-1252"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("BL");
            int r = 0;
            for (String l : csv.split("\\R")) {
                Row row = sheet.createRow(r++);
                String[] cells = l.split(";", -1);
                for (int c = 0; c < cells.length; c++) {
                    if (cells[c].matches("\\d+\\.\\d+") || r > 1 && c >= 5 && c <= 7) {
                        row.createCell(c).setCellValue(Double.parseDouble(cells[c]));
                    } else {
                        row.createCell(c).setCellValue(cells[c]);
                    }
                }
            }
            wb.write(out);
        }
        var d = ExchangeFormats.read(PROFILES.get("UBIPHARM"),
                new ExchangeFormats.Source(out.toByteArray(), "BLV_922543.xls")).orElseThrow();
        assertUbipharmBlv(d);
    }

    private static void assertUbipharmBlv(ExchangeFormats.ParsedDelivery d) {
        assertThat(d.format()).isEqualTo("BL valorisé CSV / Excel");
        assertThat(d.reference()).isEqualTo("922543");
        assertThat(d.lines()).hasSize(3);
        var acupan = line(d, "3583313242178");
        assertThat(acupan.label()).isEqualTo("ACUPAN 20MG SOL INJ AMP/2ML B/5 AFR");
        assertThat(acupan.quantity()).isEqualTo(20);
        assertThat(acupan.orderedQuantity()).isEqualTo(20);
        assertThat(acupan.unitPrice()).isEqualTo(2491);
        assertThat(acupan.publicPrice()).isEqualTo(3503);
        assertThat(acupan.vatRate()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(acupan.altCodes()).containsExactly("8076215");
        var lidene = line(d, "3400939535685");
        assertThat(lidene.freeQuantity()).isEqualTo(1);
        assertThat(lidene.altCodes()).containsExactly("3760087901474", "3953568", "9999842");
        // CIP 13 → CIP 7 : déjà donné par le fichier, pas de doublon ; CIP 7 → CIP 13 (34009 + CIP 7 + clé)
        assertThat(lidene.codes()).containsExactly("3400939535685", "3760087901474", "3953568", "9999842",
                "3400999998420");
    }

    @Test
    void ubipharmValuedDeliveryText() throws IOException {
        var d = read("UBIPHARM", "ubipharm-blv.txt");
        assertThat(d.format()).isEqualTo("BL valorisé TXT");
        assertThat(d.lines()).hasSize(3);
        var amlo = line(d, "3400937831260");
        assertThat(amlo.label()).isEqualTo("AMLODIPINE ARROW 10MG GEL B/30");
        assertThat(amlo.unitPrice()).isEqualTo(2659);
        assertThat(amlo.quantity()).isEqualTo(1);
        assertThat(amlo.codes()).contains("3783126");
        assertThat(line(d, "8041033").label()).isEqualTo("FEZOMIN C GEL B/30");
    }

    @Test
    void ubipharmExtranetOrderExport() throws IOException {
        var d = read("UBIPHARM", "ubipharm-commande.csv");
        assertThat(d.format()).isEqualTo("Commande extranet (export Excel / CSV)");
        assertThat(d.lines()).hasSize(3);
        var coxiwood = line(d, "3990000016033");
        assertThat(coxiwood.orderedQuantity()).isEqualTo(2);
        assertThat(coxiwood.quantity()).isEqualTo(1);
        assertThat(coxiwood.unitPrice()).isEqualTo(2219);
        assertThat(line(d, "3638223").quantity()).isZero();
    }

    // ------------------------------------------------------------- DUOPHARM

    @Test
    void duopharmDeliveryCsvWithoutHeader() throws IOException {
        var d = read("DUOPHARM", "duopharm-bl.csv");
        assertThat(d.format()).isEqualTo("BL CSV (export Mes bons de livraison)");
        assertThat(d.reference()).isEqualTo("733073");
        assertThat(d.date()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(d.lines()).hasSize(3);
        var amaday = line(d, "8901111073117");
        assertThat(amaday.label()).isEqualTo("AMADAY TRIO 10MG/8MG/2,5MG CPR BT/30");
        assertThat(amaday.quantity()).isEqualTo(1);
        assertThat(amaday.unitPrice()).isEqualTo(8881);
        assertThat(amaday.publicPrice()).isEqualTo(12493);
        assertThat(line(d, "3020879").quantity()).isEqualTo(2);
    }

    @Test
    void duopharmDeliveryPdfJoinsCutLabels() throws IOException {
        var d = read("DUOPHARM", "duopharm-bl.txt");
        assertThat(d.format()).isEqualTo("Bon de livraison PDF");
        assertThat(d.reference()).isEqualTo("733073");
        assertThat(d.date()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(d.lines()).hasSize(7);
        var flagyl = line(d, "3664798023022");
        assertThat(flagyl.label()).isEqualTo("FLAGYL SUSP BUV 4PC FL120ML");
        assertThat(flagyl.quantity()).isEqualTo(5);
        assertThat(flagyl.orderedQuantity()).isEqualTo(5);
        assertThat(flagyl.unitPrice()).isEqualTo(1587);
        assertThat(flagyl.publicPrice()).isEqualTo(2232);
        // désignations coupées à 30 caractères : la ligne suivante est recollée telle quelle
        assertThat(line(d, "3300000168746").label()).isEqualTo("CURAM 100MG/12,5ML SP ENF F/60ML");
        assertThat(line(d, "8906067081346").label()).isEqualTo("METFORMIN GH LP 500MG CP BTE100");
        assertThat(line(d, "3020879").label()).isEqualTo("ALGINATE SODIUM BICARBONATE ARROW 500MG/267 BT24");
        assertThat(line(d, "8906067084798").label()).isEqualTo("AMLOPERIN AT 10/10/10MG CP BT30");
        assertThat(line(d, "8906067084798").unitPrice()).isEqualTo(9750);
        assertThat(line(d, "8901111073117").label()).isEqualTo("AMADAY TRIO 10MG/8MG/2,5MG CPR BT/30");
        assertThat(line(d, "3400922031507").label()).isEqualTo("ATEPADENE GELU BT30");
    }

    // ---------------------------------------------------------------- codes

    @Test
    void cipCodesAreTriedInBothLengths() {
        assertThat(ExchangeFormats.codeVariants(List.of("3400937831260"))).containsExactly("3400937831260", "3783126");
        assertThat(ExchangeFormats.codeVariants(List.of("3783126"))).containsExactly("3783126", "3400937831260");
        assertThat(ExchangeFormats.codeVariants(List.of("200000142414"))).containsExactly("200000142414", "0200000142414");
    }
}
