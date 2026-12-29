package com.igspharma.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Contrôle d'un modèle relu chez Meta contre le catalogue IGS (en-tête document, nombre de variables). */
class TemplateStructureTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode comps(String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void conformingTemplatesHaveNoIssue() throws Exception {
        // clôture : en-tête document et 6 variables
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.CASH_CLOSED), comps("""
                [{"type":"HEADER","format":"DOCUMENT"},{"type":"BODY","text":"{{1}} {{2}} {{3}} {{4}} {{5}} {{6}}"}]"""))).isNull();
        // ouverture : sans en-tête, la même variable deux fois compte une fois
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.CASH_OPENED), comps("""
                [{"type":"BODY","text":"{{1}} {{2}} {{3}} {{4}} {{5}} {{6}} {{1}}"},{"type":"FOOTER","text":"IGS"}]"""))).isNull();
        // structure non rendue par Meta, modèle inconnu du catalogue, modèle Authentification : pas de contrôle
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.CASH_OPENED), null)).isNull();
        assertThat(WhatsAppService.structureIssue(null, comps("[{\"type\":\"BODY\",\"text\":\"{{1}}\"}]"))).isNull();
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.ACCOUNT_CODE), comps("[{\"type\":\"BODY\"}]"))).isNull();
    }

    @Test
    void missingDocumentHeaderOrWrongVariableCountIsReported() throws Exception {
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.SALE_DOCUMENT), comps("""
                [{"type":"BODY","text":"{{1}} {{2}} {{3}} {{4}} {{5}} {{6}}"}]"""))).contains("en-tête « document » (PDF) manquant");
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.MONTHLY_STATEMENT), comps("""
                [{"type":"HEADER","format":"IMAGE"},{"type":"BODY","text":"{{1}} {{2}} {{3}} {{4}} {{5}} {{6}} {{7}} {{8}}"}]""")))
                .contains("en-tête image au lieu de « document »");
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.PAYSLIP), comps("""
                [{"type":"HEADER","format":"DOCUMENT"},{"type":"BODY","text":"{{1}} {{2}} {{3}} {{4}}"}]"""))).contains("en-tête document en trop");
        assertThat(WhatsAppService.structureIssue(WaTemplates.get(WaTemplates.SALARY), comps("""
                [{"type":"BODY","text":"{{1}} {{2}} {{3}} {{4}}"}]"""))).contains("4 variable(s) dans le texte chez Meta, 5 attendue(s)");
    }
}
