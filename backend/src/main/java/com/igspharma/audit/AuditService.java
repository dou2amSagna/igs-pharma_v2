package com.igspharma.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.web.RequestTracingFilter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Traçabilité de toutes les actions sensibles. Les entrées sont ajoutées via la fonction SQL
 * {@code audit_append} (chaînage SHA-256, ajout seul) dans la transaction courante : si
 * l'opération échoue, son audit est annulé avec elle.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public void record(String action, String entityType, Object entityId, Map<String, ?> details) {
        TenantContext.State ctx = TenantContext.get();
        record(ctx.tenantId(), action, entityType, entityId, details);
    }

    public void record(UUID tenantId, String action, String entityType, Object entityId, Map<String, ?> details) {
        TenantContext.State ctx = TenantContext.get();
        String ip = null;
        String ua = null;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            ip = RequestTracingFilter.clientIp(req);
            ua = truncate(req.getHeader("User-Agent"), 300);
        }
        String json = null;
        if (details != null && !details.isEmpty()) {
            try {
                json = mapper.writeValueAsString(details);
            } catch (JsonProcessingException e) {
                json = "{\"error\":\"details non sérialisables\"}";
            }
        }
        jdbc.queryForObject(
                "select audit_append(?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)", Long.class,
                tenantId, ctx.actorType().name(), ctx.actorId(), ctx.actorName(), action, entityType,
                entityId == null ? null : entityId.toString(), json, ip, ua, MDC.get(RequestTracingFilter.MDC_REQUEST_ID));
    }

    /** Identifiants des entrées dont le chaînage est rompu (vide = journal intègre). */
    public List<Long> verify(UUID tenantId) {
        return jdbc.queryForList("select broken_id from audit_verify(?)", Long.class, tenantId);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
