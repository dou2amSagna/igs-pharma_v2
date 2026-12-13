package com.igspharma.purchasing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Brouillons de BL saisi à la main : la saisie en cours est mise de côté pour repartir à la caisse ou faire autre chose,
 * puis reprise (sur ce poste ou un autre). Rien n'entre en stock tant que le BL n'est pas enregistré ; le brouillon est
 * retiré à l'enregistrement. {@code version} refuse l'écrasement d'une reprise faite entre-temps sur un autre poste.
 */
@Service
@RequiredArgsConstructor
public class PurchaseDraftService {

    static final int MAX_BYTES = 1_500_000;
    static final int MAX_DRAFTS = 50;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public record DraftRequest(UUID supplierId, @Size(max = 200) String supplierName, @Size(max = 80) String reference,
                               Integer linesCount, Long totalTtc, @NotNull JsonNode payload, Integer version) {
    }

    public record DraftSummary(UUID id, UUID supplierId, String supplierName, String reference, int linesCount,
                               long totalTtc, int version, String createdBy, Instant createdAt, String updatedBy,
                               Instant updatedAt) {
    }

    public record Draft(DraftSummary summary, JsonNode payload) {
    }

    @Transactional(readOnly = true)
    public List<DraftSummary> list() {
        return jdbc.query("""
                select id, supplier_id, supplier_name, reference, lines_count, total_ttc, version, created_by, created_at,
                       updated_by, updated_at
                from purchase_drafts order by updated_at desc limit ?
                """, (rs, i) -> new DraftSummary(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getString(4), rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getString(8), rs.getTimestamp(9).toInstant(),
                rs.getString(10), rs.getTimestamp(11).toInstant()), MAX_DRAFTS);
    }

    @Transactional(readOnly = true)
    public Draft get(UUID id) {
        List<Draft> rows = jdbc.query("""
                select id, supplier_id, supplier_name, reference, lines_count, total_ttc, version, created_by, created_at,
                       updated_by, updated_at, payload::text
                from purchase_drafts where id = ?
                """, (rs, i) -> new Draft(new DraftSummary(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getString(8),
                rs.getTimestamp(9).toInstant(), rs.getString(10), rs.getTimestamp(11).toInstant()), read(rs.getString(12))), id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Brouillon de BL");
        }
        return rows.get(0);
    }

    /** Crée (id null) ou met à jour un brouillon. */
    @Transactional
    public DraftSummary save(UUID id, DraftRequest req) {
        String json;
        try {
            json = mapper.writeValueAsString(req.payload());
        } catch (Exception e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Brouillon illisible");
        }
        if (json.length() > MAX_BYTES) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Brouillon trop volumineux : enregistrez le BL ou scindez-le");
        }
        int lines = req.linesCount() == null ? 0 : Math.max(0, req.linesCount());
        long total = req.totalTtc() == null ? 0 : Math.max(0, req.totalTtc());
        String who = TenantContext.actorName();
        if (id == null) {
            Integer count = jdbc.queryForObject("select count(*) from purchase_drafts", Integer.class);
            if (count != null && count >= MAX_DRAFTS) {
                throw new ApiException(ErrorCode.CONFLICT, "Trop de brouillons de BL (" + MAX_DRAFTS + ") : reprenez ou supprimez les anciens");
            }
            UUID nid = UUID.randomUUID();
            jdbc.update("""
                    insert into purchase_drafts (id, tenant_id, supplier_id, supplier_name, reference, lines_count, total_ttc,
                                                 payload, created_by, updated_by)
                    values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                    """, nid, TenantContext.requireTenantId(), req.supplierId(), trim(req.supplierName(), 200),
                    trim(req.reference(), 80), lines, total, json, who, who);
            return get(nid).summary();
        }
        int n = jdbc.update("""
                update purchase_drafts set supplier_id = ?, supplier_name = ?, reference = ?, lines_count = ?, total_ttc = ?,
                       payload = ?::jsonb, version = version + 1, updated_by = ?, updated_at = now()
                where id = ? and (cast(? as integer) is null or version = cast(? as integer))
                """, req.supplierId(), trim(req.supplierName(), 200), trim(req.reference(), 80), lines, total, json, who, id,
                req.version(), req.version());
        if (n == 0) {
            if (jdbc.queryForList("select id from purchase_drafts where id = ?", UUID.class, id).isEmpty()) {
                throw ApiException.notFound("Brouillon de BL");
            }
            throw new ApiException(ErrorCode.CONFLICT, "Ce brouillon a été modifié sur un autre poste : rouvrez-le pour reprendre la dernière version");
        }
        return get(id).summary();
    }

    @Transactional
    public void delete(UUID id) {
        // 0 ligne : brouillon déjà repris ou retiré (ou d'une autre pharmacie, masqué par la RLS)
        if (jdbc.update("delete from purchase_drafts where id = ?", id) == 0) {
            throw ApiException.notFound("Brouillon de BL");
        }
    }

    private JsonNode read(String s) {
        try {
            return mapper.readTree(s);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
