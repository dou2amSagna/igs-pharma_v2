package com.igspharma.whatsapp;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Test de la console : nom affiché du numéro en clair, et refus 131037 de Meta traduit en marche à suivre. */
class WhatsAppDisplayNameTest {

    @Test
    void displayNameStatusIsReadable() {
        assertThat(WhatsAppService.nameStatusFr("APPROVED")).isEqualTo("approuvé");
        assertThat(WhatsAppService.nameStatusFr("PENDING_REVIEW")).contains("examen");
        assertThat(WhatsAppService.nameStatusFr(null)).isEqualTo("statut inconnu");
        assertThat(WhatsAppService.nameStatusFr("OTHER")).isEqualTo("OTHER");
    }

    @Test
    void error131037ExplainsTheDisplayNameApproval() {
        String raw = "(#131037) WhatsApp provided number needs display name approval before message can be sent. (code 131037)";
        assertThat(WhatsAppService.explainSendError(raw, "refusé par Meta"))
                .contains("nom affiché").contains("WhatsApp Manager").contains("refusé par Meta").contains("code PIN");
        assertThat(WhatsAppService.explainSendError("(#131030) Recipient not in allowed list", null))
                .isEqualTo("(#131030) Recipient not in allowed list");
        assertThat(WhatsAppService.explainSendError(null, null)).isNull();
    }
}
