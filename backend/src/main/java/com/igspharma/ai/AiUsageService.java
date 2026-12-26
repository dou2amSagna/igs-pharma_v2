package com.igspharma.ai;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Consommation de l'assistant IA : une ligne par question ou document lu (jetons, coût estimé, contextes retenus), sans
 * le texte échangé. Sert au plafond mensuel de chaque pharmacie et au suivi des coûts dans la console.
 */
@Service
@RequiredArgsConstructor
public class AiUsageService {

    static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    private final JdbcTemplate jdbc;

    /** Une pharmacie, ce mois-ci : questions et documents traités (calls), jetons, coût estimé. */
    public record Month(int calls, long inputTokens, long outputTokens, BigDecimal costUsd, int limit) {
        public int left() {
            return limit <= 0 ? Integer.MAX_VALUE : Math.max(0, limit - calls);
        }
    }

    /** Ligne de la console : consommation du mois d'une pharmacie. */
    public record TenantMonth(UUID tenantId, String code, String name, int questions, int documents, int reviews,
                              int errors, long inputTokens, long outputTokens, BigDecimal costUsd,
                              java.time.Instant lastAt) {
    }

    static Timestamp monthStart() {
        return Timestamp.from(LocalDate.now(DAKAR).withDayOfMonth(1).atStartOfDay(DAKAR).toInstant());
    }

    @Transactional(readOnly = true)
    public Month month(int limit) {
        Map<String, Object> r = jdbc.queryForMap("""
                select count(*) filter (where ok) as calls, coalesce(sum(input_tokens), 0) as inp,
                       coalesce(sum(output_tokens), 0) as outp, coalesce(sum(cost_usd), 0) as cost
                from ai_usage where tenant_id = ? and created_at >= ? and feature <> 'TEST'""",
                TenantContext.requireTenantId(), monthStart());
        return new Month(((Number) r.get("calls")).intValue(), ((Number) r.get("inp")).longValue(),
                ((Number) r.get("outp")).longValue(), (BigDecimal) r.get("cost"), limit);
    }

    /** Refuse l'appel si la pharmacie a atteint son plafond du mois. */
    public void checkQuota(PlatformAiConfig.Conf conf) {
        if (conf.monthlyLimit() > 0 && month(conf.monthlyLimit()).left() <= 0) {
            throw new ApiException(ErrorCode.TOO_MANY_REQUESTS, "Plafond mensuel de l'assistant IA atteint pour la pharmacie ("
                    + conf.monthlyLimit() + " requêtes) : il se renouvelle le 1er du mois, ou contactez IGS Pharma");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String feature, PlatformAiConfig.Conf conf, String model, AiTypes.Usage u, int calls, String topics,
                       String error) {
        UUID tenant = TenantContext.requireTenantId();
        jdbc.update("""
                insert into ai_usage (tenant_id, feature, provider, model, user_id, user_name, calls, input_tokens,
                                      output_tokens, cached_tokens, cost_usd, topics, ok, error)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                tenant, feature, conf.provider().name(), model == null ? "" : model, TenantContext.actorId(),
                TenantContext.actorName(), Math.max(1, Math.min(calls, 30_000)), u.input(), u.output(), u.cached(),
                conf.cost(u), topics == null ? null : topics.length() > 200 ? topics.substring(0, 200) : topics,
                error == null, error == null ? null : error.length() > 300 ? error.substring(0, 300) : error);
    }

    /** Console : consommation du mois de chaque pharmacie (toutes pharmacies). */
    @Transactional(readOnly = true)
    public List<TenantMonth> byTenant() {
        return TenantContext.asPlatform(() -> jdbc.query("""
                select t.id, t.code, t.name,
                       count(*) filter (where u.feature = 'CHAT') as q, count(*) filter (where u.feature = 'DOCUMENT') as d,
                       count(*) filter (where u.feature = 'REORDER') as r, count(*) filter (where not u.ok) as e,
                       coalesce(sum(u.input_tokens), 0) as inp, coalesce(sum(u.output_tokens), 0) as outp,
                       coalesce(sum(u.cost_usd), 0) as cost, max(u.created_at) as last_at
                from ai_usage u join tenants t on t.id = u.tenant_id
                where u.created_at >= ?
                group by t.id, t.code, t.name order by cost desc""", (rs, i) -> new TenantMonth(
                rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getInt("q"),
                rs.getInt("d"), rs.getInt("r"), rs.getInt("e"), rs.getLong("inp"), rs.getLong("outp"),
                rs.getBigDecimal("cost"), rs.getTimestamp("last_at") == null ? null : rs.getTimestamp("last_at").toInstant()),
                monthStart()));
    }
}
