package com.igspharma.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.util.SecretBox;
import com.igspharma.config.AppProperties;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Réglage de l'assistant IA, commun à toutes les pharmacies (console › IA, table {@code platform_ai}). La clé de l'API
 * est chiffrée (SecretBox) et n'est jamais renvoyée.
 */
@Component
@RequiredArgsConstructor
public class PlatformAiConfig {

    static final String PURPOSE = "ai-platform-key";

    /** Usages qui peuvent être ouverts ou fermés dans la console. */
    public static final List<String> FEATURES = List.of("chat", "help", "reorder", "documents", "dico");

    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final AuditService audit;

    /** Réglage en vigueur (clé en clair : usage serveur seulement). */
    public record Conf(boolean enabled, AiProvider provider, String model, String visionModel, String baseUrl,
                       String apiKey, Set<String> features, int monthlyLimit, BigDecimal priceInput,
                       BigDecimal priceOutput, Set<String> disabledTenants) {

        public boolean ready() {
            return enabled && apiKey != null && !apiKey.isBlank() && model != null && !model.isBlank()
                    && baseUrl != null && !baseUrl.isBlank();
        }

        public boolean has(String feature) {
            return features.contains(feature);
        }

        public String documentModel() {
            return visionModel == null || visionModel.isBlank() ? model : visionModel;
        }

        /** Coût estimé en dollars ; jetons lus dans le cache du fournisseur comptés à 10 % du prix d'entrée. */
        public BigDecimal cost(AiTypes.Usage u) {
            BigDecimal m = BigDecimal.valueOf(1_000_000);
            return priceInput.multiply(BigDecimal.valueOf(u.input()))
                    .add(priceInput.multiply(BigDecimal.valueOf(u.cached())).multiply(new BigDecimal("0.1")))
                    .add(priceOutput.multiply(BigDecimal.valueOf(u.output())))
                    .divide(m, 6, java.math.RoundingMode.HALF_UP);
        }
    }

    /** Réglage affiché dans la console (sans la clé). */
    public record View(boolean enabled, boolean ready, String provider, String providerLabel, String model,
                       String visionModel, String baseUrl, String defaultUrl, boolean keySet, String keyHint,
                       Map<String, Boolean> features, int monthlyLimit, BigDecimal priceInput, BigDecimal priceOutput,
                       List<String> disabledTenants, boolean images, boolean pdf, Map<String, Object> lastTest,
                       Instant updatedAt, String updatedBy) {
    }

    public record SaveRequest(Boolean enabled, @Size(max = 20) String provider, @Size(max = 80) String model,
                              @Size(max = 80) String visionModel, @Size(max = 200) String baseUrl,
                              @Size(max = 2000) String apiKey, Boolean clearKey, Map<String, Boolean> features,
                              @Min(0) Integer monthlyLimit, @DecimalMin("0") BigDecimal priceInput,
                              @DecimalMin("0") BigDecimal priceOutput, List<@Size(max = 60) String> disabledTenants) {
    }

    private Map<String, Object> row() {
        List<Map<String, Object>> rows = jdbc.queryForList("select * from platform_ai where id = 1");
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Set<String> features(Object json) {
        Map<String, Boolean> m = readMap(json);
        Set<String> out = new LinkedHashSet<>();
        FEATURES.forEach(f -> {
            if (m == null || !m.containsKey(f) || Boolean.TRUE.equals(m.get(f))) {
                out.add(f);
            }
        });
        return out;
    }

    private Map<String, Boolean> readMap(Object json) {
        if (json == null) {
            return null;
        }
        try {
            return mapper.readValue(json.toString(), new TypeReference<Map<String, Boolean>>() {
            });
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> readList(Object json) {
        if (json == null) {
            return List.of();
        }
        try {
            return mapper.readValue(json.toString(), new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    /** Réglage en vigueur ; sans ligne en base : IA coupée. */
    public Conf current() {
        Map<String, Object> r = row();
        if (r == null) {
            return new Conf(false, AiProvider.ANTHROPIC, AiProvider.ANTHROPIC.defaultModel(), null,
                    AiProvider.ANTHROPIC.defaultUrl(), null, new LinkedHashSet<>(FEATURES), 1000, new BigDecimal("0.10"),
                    new BigDecimal("0.50"), Set.of());
        }
        AiProvider p = AiProvider.of((String) r.get("provider"));
        String url = (String) r.get("base_url");
        Set<String> disabled = new LinkedHashSet<>();
        readList(r.get("disabled_tenants")).forEach(c -> disabled.add(c.trim().toUpperCase()));
        return new Conf(Boolean.TRUE.equals(r.get("enabled")), p, (String) r.get("model"), (String) r.get("vision_model"),
                url == null || url.isBlank() ? p.defaultUrl() : url.trim(),
                SecretBox.open(props.jwt().secret(), PURPOSE, (String) r.get("api_key_enc")), features(r.get("features")),
                ((Number) r.get("monthly_limit")).intValue(), (BigDecimal) r.get("price_input"),
                (BigDecimal) r.get("price_output"), disabled);
    }

    @Transactional(readOnly = true)
    public View view() {
        Map<String, Object> r = row();
        Conf c = current();
        String key = c.apiKey();
        Map<String, Boolean> f = new LinkedHashMap<>();
        FEATURES.forEach(x -> f.put(x, c.has(x)));
        Map<String, Object> lastTest = null;
        if (r != null && r.get("last_test") != null) {
            try {
                lastTest = mapper.readValue(r.get("last_test").toString(), new TypeReference<Map<String, Object>>() {
                });
            } catch (Exception e) {
                lastTest = null;
            }
        }
        String rawUrl = r == null ? null : (String) r.get("base_url");
        return new View(c.enabled(), c.ready(), c.provider().name(), c.provider().label(), c.model(), c.visionModel(),
                rawUrl == null ? "" : rawUrl, c.provider().defaultUrl(), key != null && !key.isBlank(),
                key == null || key.length() < 8 ? "" : key.substring(0, Math.min(7, key.length() - 4)) + "…" + key.substring(key.length() - 4),
                f, c.monthlyLimit(), c.priceInput(), c.priceOutput(), List.copyOf(c.disabledTenants()),
                c.provider().images(), c.provider().pdf(), lastTest,
                r == null || r.get("updated_at") == null ? null : ((Timestamp) r.get("updated_at")).toInstant(),
                r == null ? null : (String) r.get("updated_by"));
    }

    @Transactional
    public View save(SaveRequest req, String by) {
        jdbc.update("insert into platform_ai (id) values (1) on conflict (id) do nothing");
        Map<String, Object> details = new LinkedHashMap<>();
        if (req.provider() != null && !req.provider().isBlank()) {
            AiProvider p;
            try {
                p = AiProvider.valueOf(req.provider().trim());
            } catch (IllegalArgumentException e) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Fournisseur d'IA inconnu : " + req.provider());
            }
            jdbc.update("update platform_ai set provider = ? where id = 1", p.name());
            details.put("fournisseur", p.name());
        }
        if (req.model() != null) {
            String m = req.model().trim();
            if (!m.isEmpty() && !m.matches("[A-Za-z0-9._:/@-]{2,80}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Nom de modèle invalide (lettres, chiffres, . - _ : /)");
            }
            jdbc.update("update platform_ai set model = ? where id = 1", m.isEmpty() ? AiProvider.of(provider()).defaultModel() : m);
            details.put("modèle", m);
        }
        if (req.visionModel() != null) {
            String m = req.visionModel().trim();
            if (!m.isEmpty() && !m.matches("[A-Za-z0-9._:/@-]{2,80}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Nom du modèle de lecture des documents invalide");
            }
            jdbc.update("update platform_ai set vision_model = ? where id = 1", m.isEmpty() ? null : m);
        }
        if (req.baseUrl() != null) {
            String u = req.baseUrl().trim().replaceAll("/+$", "");
            if (!u.isEmpty() && !u.matches("https://[A-Za-z0-9.-]+(:\\d+)?(/[A-Za-z0-9._~/-]*)?") && !u.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?(/[A-Za-z0-9._~/-]*)?")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Adresse de l'API : https://… (http seulement sur cette machine)");
            }
            jdbc.update("update platform_ai set base_url = ? where id = 1", u.isEmpty() ? null : u);
        }
        if (Boolean.TRUE.equals(req.clearKey())) {
            jdbc.update("update platform_ai set api_key_enc = null where id = 1");
            details.put("clé", "retirée");
        } else if (req.apiKey() != null && !req.apiKey().isBlank()) {
            String k = req.apiKey().trim();
            if (k.length() < 20 || k.contains(" ")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Clé trop courte : copiez la clé d'API complète");
            }
            jdbc.update("update platform_ai set api_key_enc = ? where id = 1", SecretBox.seal(props.jwt().secret(), PURPOSE, k));
            details.put("clé", "remplacée");
        }
        if (req.features() != null) {
            Map<String, Boolean> f = new LinkedHashMap<>();
            FEATURES.forEach(x -> f.put(x, !Boolean.FALSE.equals(req.features().get(x))));
            jdbc.update("update platform_ai set features = ?::jsonb where id = 1", json(f));
            details.put("usages", f);
        }
        if (req.monthlyLimit() != null) {
            jdbc.update("update platform_ai set monthly_limit = ? where id = 1", req.monthlyLimit());
            details.put("plafond", req.monthlyLimit());
        }
        if (req.priceInput() != null) {
            jdbc.update("update platform_ai set price_input = ? where id = 1", req.priceInput());
        }
        if (req.priceOutput() != null) {
            jdbc.update("update platform_ai set price_output = ? where id = 1", req.priceOutput());
        }
        if (req.disabledTenants() != null) {
            List<String> codes = req.disabledTenants().stream().map(c -> c == null ? "" : c.trim().toUpperCase())
                    .filter(c -> !c.isEmpty()).distinct().toList();
            jdbc.update("update platform_ai set disabled_tenants = ?::jsonb where id = 1", json(codes));
            details.put("pharmacies exclues", codes);
        }
        if (req.enabled() != null) {
            jdbc.update("update platform_ai set enabled = ? where id = 1", req.enabled());
            details.put("activé", req.enabled());
        }
        jdbc.update("update platform_ai set updated_at = now(), updated_by = ? where id = 1", by);
        audit.record("PLATFORM_AI_SETTINGS", "Platform", null, details);
        return view();
    }

    private String provider() {
        Map<String, Object> r = row();
        return r == null ? null : (String) r.get("provider");
    }

    @Transactional
    public void recordTest(boolean ok, String detail) {
        jdbc.update("insert into platform_ai (id) values (1) on conflict (id) do nothing");
        Map<String, Object> lt = new LinkedHashMap<>();
        lt.put("at", Instant.now().toString());
        lt.put("ok", ok);
        lt.put("detail", detail);
        jdbc.update("update platform_ai set last_test = ?::jsonb where id = 1", json(lt));
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
