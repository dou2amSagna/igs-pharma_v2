package com.igspharma.whatsapp;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Catalogue des modèles WhatsApp IGS : chaque modèle doit être accepté tel quel par Meta (nom, variables numérotées
 * de 1 à n sans trou, ni au début ni à la fin du texte, un exemple par variable, 1 024 caractères au plus).
 */
class WaTemplatesTest {

    private static final Pattern VAR = Pattern.compile("\\{\\{(\\d+)}}");

    @Test
    void everyTemplateFollowsMetaRules() {
        assertThat(WaTemplates.all()).hasSizeGreaterThanOrEqualTo(13);
        for (WaTemplates.Def d : WaTemplates.all()) {
            assertThat(d.name()).as(d.name()).matches("[a-z0-9_]{1,60}");
            assertThat(WhatsAppService.ALERTS).as("type d'envoi de %s", d.name()).containsKey(d.alert());
            Matcher m = VAR.matcher(d.body());
            TreeSet<Integer> vars = new TreeSet<>();
            while (m.find()) {
                vars.add(Integer.parseInt(m.group(1)));
            }
            assertThat(vars).as("variables de %s", d.name()).isNotEmpty();
            assertThat(vars.first()).isEqualTo(1);
            assertThat(vars.last()).as("variables sans trou dans %s", d.name()).isEqualTo(vars.size());
            assertThat(d.examples()).as("un exemple par variable dans %s", d.name()).hasSize(vars.size());
            assertThat(d.body().trim()).as("début ou fin sur une variable dans %s", d.name())
                    .doesNotStartWith("{{").doesNotEndWith("}}").doesNotEndWith("}}.");
            String sample = d.render(d.examples());
            assertThat(sample).as("taille de %s", d.name()).hasSizeLessThanOrEqualTo(1024).doesNotContain("{{");
            d.examples().forEach(x -> assertThat(x).doesNotContain("\n").isNotBlank());
        }
    }

    @Test
    void valuesAreCleanedAndSecretsMasked() {
        WaTemplates.Msg access = WaTemplates.msg(WaTemplates.ACCOUNT_ACCESS, "Awa", "Pharmacie\nTest", "awa", "PH-T", "https://x/login", 72);
        assertThat(access.params()).containsExactly("Awa", "Pharmacie, Test", "awa", "PH-T", "https://x/login", "72");
        assertThat(access.def().render(access.params())).contains("awa").contains("PH-T").doesNotContain("••••••");
        // le mot de passe part seul, dans le modèle Authentification (Meta le refuse dans un modèle Utilitaire)
        WaTemplates.Msg msg = WaTemplates.msg(WaTemplates.ACCOUNT_CODE, "Secret-123");
        assertThat(msg.def().category()).isEqualTo(WaTemplates.Category.AUTHENTICATION);
        assertThat(msg.def().renderMasked(msg.params())).contains("••••••").doesNotContain("Secret-123");
        assertThat(msg.def().render(msg.params())).contains("Secret-123");
        assertThat(WaTemplates.all()).filteredOn(d -> d.category() == WaTemplates.Category.AUTHENTICATION)
                .extracting(WaTemplates.Def::name).containsExactly(WaTemplates.ACCOUNT_CODE);
        assertThat(WaTemplates.msg(WaTemplates.SAVINGS, "A", null, "1 F", "27/12/2026", "0 F").params().get(1)).isEqualTo("—");
        assertThatThrownBy(() -> WaTemplates.msg(WaTemplates.SAVINGS, "trop peu")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WaTemplates.msg("inconnu")).isInstanceOf(IllegalArgumentException.class);
        assertThat(List.of(WaTemplates.get(WaTemplates.CASH_CLOSED).header(), WaTemplates.get(WaTemplates.SALE_DOCUMENT).header(),
                WaTemplates.get(WaTemplates.MONTHLY_STATEMENT).header())).containsOnly(WaTemplates.Header.DOCUMENT);
    }

    @Test
    void longValuesAreShortenedToFitMetaLimit() {
        String big = "x".repeat(300);
        Object[] v = new Object[17];
        java.util.Arrays.fill(v, big);
        WaTemplates.Msg msg = WaTemplates.msg(WaTemplates.DAILY_REPORT, v);
        assertThat(msg.def().render(msg.params()).length()).isLessThanOrEqualTo(WaTemplates.MAX_TEXT);
        assertThat(msg.params()).allSatisfy(p -> assertThat(p).isNotBlank());
        // une valeur courte n'est pas touchée
        WaTemplates.Msg small = WaTemplates.msg(WaTemplates.SAVINGS, "Awa", "Pharmacie", "1 F", "27/12/2026", "0 F");
        assertThat(small.params()).containsExactly("Awa", "Pharmacie", "1 F", "27/12/2026", "0 F");
    }
}
