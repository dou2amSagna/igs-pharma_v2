package com.igspharma.stock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Gestion des stocks › Ajuster le stock : QR code affiché au poste, téléphone sans compte qui cherche un produit,
 * vérifie l'écart puis valide ; le stock devient le compte, l'ajustement est gardé, le QR fermé coupe le téléphone.
 */
class StockAdjustPhoneIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired StockAdjustPhoneService service;
    @Autowired StockService stock;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private <T> T asDemo(Supplier<T> action) {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false, TenantContext.ActorType.USER,
                null, "Titulaire test"), () -> new TransactionTemplate(txManager).execute(s -> action.get()));
    }

    private JsonNode phone(String path, String token, Map<String, Object> body, int expected) throws Exception {
        var req = post("/api/v1/public/stock-adjust-phone" + path).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body));
        if (token != null) {
            req = req.header("X-Adjust-Token", token);
        }
        String out = mvc.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return out.isBlank() ? null : mapper.readTree(out);
    }

    @Test
    void phoneChecksThenSetsTheShelfCountAndStopsWhenTheQrIsClosed() throws Exception {
        UUID productId = asDemo(() -> jdbc.queryForObject("""
                select p.id from products p join batches b on b.product_id = p.id
                where p.track_stock and p.status = 'ACTIVE' and b.sealed_boxes >= 3
                order by p.name limit 1
                """, UUID.class));
        StockDtos.ProductStock before = asDemo(() -> stock.productStock(productId));
        int upb = before.retailEnabled() && before.unitsPerBox() > 1 ? before.unitsPerBox() : 1;
        StockAdjustPhoneService.LinkResponse link = asDemo(service::open);
        try {
            // nom obligatoire, jeton inconnu refusé
            phone("/join", null, Map.of("token", link.token(), "name", "A"), 400);
            phone("/join", null, Map.of("token", "inconnu", "name", "Awa Diop"), 401);
            JsonNode joined = phone("/join", null, Map.of("token", link.token(), "name", "Awa Diop"), 200);
            assertThat(joined.get("reasons").size()).isEqualTo(4);

            String name = before.productName();
            String hits = mvc.perform(get("/api/v1/public/stock-adjust-phone/search").header("X-Adjust-Token", link.token())
                    .param("q", name.substring(0, Math.min(6, name.length())))).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(hits).contains(productId.toString());

            // vérifier : écart montré, stock inchangé
            int target = Math.max(0, before.totalUnits() - upb); // une boîte de moins
            JsonNode check = phone("/adjust", link.token(), Map.of("productId", productId.toString(), "boxes", target / upb,
                    "units", target % upb, "name", "Awa Diop", "dryRun", true), 200);
            assertThat(check.get("applied").asBoolean()).isFalse();
            assertThat(check.get("deltaUnits").asInt()).isEqualTo(target - before.totalUnits());
            assertThat(asDemo(() -> stock.productStock(productId)).totalUnits()).isEqualTo(before.totalUnits());

            // valider : le stock devient le compte, l'ajustement est suivi au poste
            JsonNode done = phone("/adjust", link.token(), Map.of("productId", productId.toString(), "boxes", target / upb,
                    "units", target % upb, "name", "Awa Diop", "reason", "Correction du stock", "dryRun", false), 200);
            assertThat(done.get("applied").asBoolean()).isTrue();
            assertThat(done.get("beforeUnits").asInt()).isEqualTo(before.totalUnits());
            assertThat(asDemo(() -> stock.productStock(productId)).totalUnits()).isEqualTo(target);
            StockAdjustPhoneService.LinkState state = asDemo(service::current);
            assertThat(state.open()).isTrue();
            assertThat(state.entries()).hasSize(1);
            assertThat(state.entries().get(0).phoneName()).isEqualTo("Awa Diop");
            assertThat(state.entries().get(0).reason()).isEqualTo("Correction du stock");
            assertThat(asDemo(() -> jdbc.queryForObject("""
                    select count(*) from stock_movements where product_id = ? and reference_type = 'STOCK_ADJUST_PHONE'
                    """, Integer.class, productId))).isPositive();

            // QR fermé : le téléphone ne peut plus rien changer
            asDemo(() -> service.close(link.id()));
            phone("/adjust", link.token(), Map.of("productId", productId.toString(), "boxes", 0, "name", "Awa Diop",
                    "dryRun", false), 401);
            assertThat(asDemo(() -> stock.productStock(productId)).totalUnits()).isEqualTo(target);
        } finally {
            asDemo(() -> stock.setTotalUnits(productId, cur -> before.totalUnits(), "Test", "remise en état", null, null));
        }
    }
}
