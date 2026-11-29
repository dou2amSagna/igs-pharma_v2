package com.igspharma.purchasing;

import com.igspharma.common.api.ApiException;
import com.igspharma.importexport.Tabular;
import com.igspharma.purchasing.domain.ExchangeConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeFormatsTest {

    static final ExchangeConfig.OrderFormat ORDER = new ExchangeConfig.OrderFormat(";", "WINDOWS-1252", true, "CIP", true,
            List.of(new ExchangeConfig.Column("CODE", "CODE"), new ExchangeConfig.Column("DESIGNATION", "LABEL"),
                    new ExchangeConfig.Column("QTE", "QUANTITY"), new ExchangeConfig.Column("CLIENT", "ACCOUNT")));

    @Test
    void orderCsvFollowsSupplierFormat() {
        byte[] csv = ExchangeFormats.orderCsv(ORDER, List.of(
                new ExchangeFormats.OrderRow("3400936094931", "Doliprane 1000 mg; B/8", 12, 1300),
                new ExchangeFormats.OrderRow("3400930000017", "Sérum phy", 3, 500)), "C-778", "BC-2026-000001",
                LocalDate.of(2026, 11, 29));
        String text = new String(csv, Charset.forName("WINDOWS-1252"));
        assertThat(text.split("\r\n")).containsExactly(
                "CODE;DESIGNATION;QTE;CLIENT",
                "3400936094931;\"Doliprane 1000 mg; B/8\";12;C-778",
                "3400930000017;Sérum phy;3;C-778");
        assertThat(csv).doesNotContain((byte) 0xC3); // pas d'UTF-8 : « é » sur un octet
    }

    @Test
    void deliveryCsvIsMappedByProfileColumns() {
        String csv = "Code CIP;Désignation;Qté;UG;Lot;Péremption;PU HT\n"
                + "3400936094931;Doliprane 1000;10;1;L77;31/03/2028;1 300\n"
                + ";TOTAL;;;;;13 000\n"
                + "3400930000017;Sérum;5;;S1;06/2027;450,50\n";
        var profile = new ExchangeConfig.DeliveryCsv(Map.of("code", "Code CIP", "label", "Désignation", "quantity", "Qté",
                "freeQuantity", "UG", "lot", "Lot", "expiry", "Péremption", "unitPrice", "PU HT"), "dd/MM/yyyy");
        var parsed = ExchangeFormats.parseRows(Tabular.read(csv.getBytes(StandardCharsets.UTF_8), "bl.csv"), profile);
        assertThat(parsed.lines()).hasSize(2);
        assertThat(parsed.ignoredRows()).isEqualTo(1);
        var first = parsed.lines().getFirst();
        assertThat(first.quantity()).isEqualTo(10);
        assertThat(first.freeQuantity()).isEqualTo(1);
        assertThat(first.unitPrice()).isEqualTo(1300);
        assertThat(first.expiry()).isEqualTo(LocalDate.of(2028, 3, 31));
        var second = parsed.lines().get(1);
        assertThat(second.expiry()).isEqualTo(LocalDate.of(2027, 6, 30)); // mm/aaaa = fin de mois
        assertThat(second.unitPrice()).isEqualTo(451);
    }

    @Test
    void deliveryPdfTextUsesLinePattern() {
        String text = """
                LABOREX SENEGAL
                BL N° BL-88231   Date : 29/11/2026
                Code          Désignation              Lot      Péremption Qté UG  PU
                3400936094931 DOLIPRANE 1000MG CP B/8  L2401    31/12/2027 20  2   1 300
                3400930000017 SERUM PHYSIOLOGIQUE      SP9      30/06/2027 5   0   450
                Total HT 28 250
                """;
        var pdf = new ExchangeConfig.DeliveryPdf(
                "^(?<code>\\d{6,14})\\s+(?<label>.+?)\\s+(?<lot>[A-Z0-9-]+)\\s+(?<expiry>\\d{2}/\\d{2}/\\d{4})\\s+(?<quantity>\\d+)\\s+(?<free>\\d+)\\s+(?<price>[\\d ]+)$",
                "(?i)BL\\s*N°\\s*(?<ref>[A-Z0-9-]+)", "dd/MM/yyyy");
        var parsed = ExchangeFormats.parseText(text, pdf);
        assertThat(parsed.reference()).isEqualTo("BL-88231");
        assertThat(parsed.lines()).hasSize(2);
        assertThat(parsed.lines().getFirst().label()).isEqualTo("DOLIPRANE 1000MG CP B/8");
        assertThat(parsed.lines().getFirst().quantity()).isEqualTo(20);
        assertThat(parsed.lines().getFirst().freeQuantity()).isEqualTo(2);
        assertThat(parsed.lines().getFirst().unitPrice()).isEqualTo(1300);
        assertThatThrownBy(() -> ExchangeFormats.parseText("rien d'exploitable", pdf)).isInstanceOf(ApiException.class);
    }

    @Test
    void amountsAndDates() {
        assertThat(ExchangeFormats.amount("1 234,50")).isEqualByComparingTo(new BigDecimal("1234.50"));
        assertThat(ExchangeFormats.amount("1.234,50")).isEqualByComparingTo(new BigDecimal("1234.50"));
        assertThat(ExchangeFormats.amount("1,234.50")).isEqualByComparingTo(new BigDecimal("1234.50"));
        assertThat(ExchangeFormats.amount("1 600 F")).isEqualByComparingTo(new BigDecimal("1600"));
        assertThat(ExchangeFormats.date("2027-05-31", "dd/MM/yyyy")).isEqualTo(LocalDate.of(2027, 5, 31));
        assertThat(ExchangeFormats.date("02/28", null)).isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(ExchangeFormats.date("n/a", null)).isNull();
    }

    @Test
    void invalidProfilesAreRejected() {
        var bad = new ExchangeConfig(new ExchangeConfig.OrderFormat(";;", "ZZZ", true, "GTIN", false,
                List.of(new ExchangeConfig.Column("X", "PRICE"))), null,
                new ExchangeConfig.DeliveryPdf("(?<code>\\d+", null, null));
        assertThatThrownBy(() -> ExchangeFormats.validate(bad)).isInstanceOf(ApiException.class)
                .hasMessageContaining("separator").hasMessageContaining("codeType").hasMessageContaining("PRICE")
                .hasMessageContaining("expression");
    }
}
