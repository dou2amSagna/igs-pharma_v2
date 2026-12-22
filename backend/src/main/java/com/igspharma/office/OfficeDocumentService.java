package com.igspharma.office;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Outils de l'officine (assistance administrative, position, Pharma ML) : un document JSON par sujet et par pharmacie.
 * <ul>
 *   <li>{@code position} : coordonnées, repères, étapes de la visite guidée (photos comprises) et itinéraires ;</li>
 *   <li>{@code letterhead} : modèle, couleurs et textes du papier à en-tête ;</li>
 *   <li>{@code docdesign} : présentation des factures, proformas et rapports (aussi lue par les PDF du serveur) ;</li>
 *   <li>{@code letters} : modèles personnels et lettres enregistrées ;</li>
 *   <li>{@code signature} : signature manuscrite du pharmacien (lue et changée seulement par ceux qui signent) ;</li>
 *   <li>{@code pharmaml} : paramètres non secrets des répartiteurs, commandes transmises et journal des échanges.</li>
 * </ul>
 * Lecture : tout utilisateur connecté (sauf signature et Pharma ML). Écriture : pharmaciens et titulaire (paramètres),
 * gestion des achats (Pharma ML). Chaque enregistrement porte une version : une modification faite entre-temps par un
 * autre poste n'est jamais écrasée sans le savoir.
 */
@Service
@RequiredArgsConstructor
public class OfficeDocumentService {

    /** Droits qui permettent de signer et de régler les documents de la pharmacie. */
    static final List<String> SIGNERS = List.of("PERM_settings:write", "PERM_rx:validate");
    static final List<String> BUYERS = List.of("PERM_purchase:manage");

    enum Kind {
        POSITION(4_000_000, null, SIGNERS),
        LETTERHEAD(1_000_000, null, SIGNERS),
        /** Format des factures, proformas et rapports : lu par tous les postes, réglé par le titulaire (réglages). */
        DOCDESIGN(20_000, null, List.of("PERM_settings:write")),
        LETTERS(3_000_000, null, SIGNERS),
        /** Signature manuscrite de la pharmacie : utilisée par les signataires, remplacée par le titulaire seul (réglages). */
        SIGNATURE(600_000, SIGNERS, List.of("PERM_settings:write")),
        PHARMAML(2_000_000, BUYERS, BUYERS),
        /** Mots de passe et clés des répartiteurs, chiffrés : jamais lus ni écrits par l'API (service Pharma ML seul). */
        PHARMAML_SECRETS(100_000, List.of(), List.of());

        final int maxBytes;
        final List<String> read;
        final List<String> write;

        Kind(int maxBytes, List<String> read, List<String> write) {
            this.maxBytes = maxBytes;
            this.read = read;
            this.write = write;
        }

        String code() {
            return name().toLowerCase();
        }

        static Kind of(String code) {
            return Arrays.stream(values()).filter(k -> k.code().equals(code)).findFirst()
                    .orElseThrow(() -> ApiException.notFound("Document"));
        }
    }

    public record DocumentView(String kind, JsonNode data, int version, Instant updatedAt, String updatedBy) {
    }

    public record SaveRequest(@NotNull JsonNode data, Integer version) {
    }

    private static final Set<String> AUDITED = Set.of("position", "letterhead", "signature", "docdesign");

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public DocumentView get(String code) {
        Kind k = Kind.of(code);
        if (k.read != null) {
            require(k.read, "Accès réservé");
        }
        return read(k);
    }

    @Transactional
    public DocumentView save(String code, SaveRequest req) {
        Kind k = Kind.of(code);
        require(k.write, "Modification réservée");
        String json;
        try {
            json = mapper.writeValueAsString(req.data());
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document illisible");
        }
        if (!req.data().isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document attendu sous forme d'objet");
        }
        if (json.length() > k.maxBytes) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document trop lourd (" + (json.length() / 1024) + " Ko, "
                    + (k.maxBytes / 1024) + " Ko au plus) : réduisez ou retirez des photos");
        }
        UUID tenant = TenantContext.requireTenantId();
        DocumentView cur = read(k);
        if (req.version() != null && req.version() != cur.version()) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION, "Modifié entre-temps"
                    + (cur.updatedBy() == null ? "" : " par " + cur.updatedBy()) + " : rechargez la page avant d'enregistrer");
        }
        jdbc.update("""
                        insert into office_documents (tenant_id, kind, data, version, updated_at, updated_by)
                        values (?, ?, ?::jsonb, 1, now(), ?)
                        on conflict (tenant_id, kind) do update set data = excluded.data,
                            version = office_documents.version + 1, updated_at = now(), updated_by = excluded.updated_by""",
                tenant, k.code(), json, cut(TenantContext.actorName()));
        if (AUDITED.contains(k.code())) {
            audit.record("OFFICE_DOCUMENT_SAVED", "OfficeDocument", null, Map.of("kind", k.code()));
        }
        return read(k);
    }

    /** Document lu par le serveur lui-même (Pharma ML : paramètres et secrets), sans contrôle de droit. */
    @Transactional(readOnly = true)
    public JsonNode data(String code) {
        return read(Kind.of(code)).data();
    }

    /** Enregistrement par le serveur lui-même (secrets Pharma ML), le droit étant vérifié par l'appelant. */
    @Transactional
    public void saveInternal(String code, JsonNode data) {
        Kind k = Kind.of(code);
        try {
            jdbc.update("""
                            insert into office_documents (tenant_id, kind, data, version, updated_at, updated_by)
                            values (?, ?, ?::jsonb, 1, now(), ?)
                            on conflict (tenant_id, kind) do update set data = excluded.data,
                                version = office_documents.version + 1, updated_at = now(), updated_by = excluded.updated_by""",
                    TenantContext.requireTenantId(), k.code(), mapper.writeValueAsString(data), cut(TenantContext.actorName()));
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document illisible");
        }
    }

    private DocumentView read(Kind k) {
        UUID tenant = TenantContext.requireTenantId();
        List<DocumentView> rows = jdbc.query("select data::text as data, version, updated_at, updated_by from office_documents "
                + "where tenant_id = ? and kind = ?", (rs, i) -> {
            Timestamp at = rs.getTimestamp("updated_at");
            return new DocumentView(k.code(), parse(rs.getString("data")), rs.getInt("version"),
                    at == null ? null : at.toInstant(), rs.getString("updated_by"));
        }, tenant, k.code());
        return rows.isEmpty() ? new DocumentView(k.code(), mapper.createObjectNode(), 0, null, null) : rows.get(0);
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json == null ? "{}" : json);
        } catch (JsonProcessingException e) {
            return mapper.createObjectNode();
        }
    }

    static void require(List<String> authorities, String message) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        boolean ok = a != null && a.getAuthorities().stream().anyMatch(g -> authorities.contains(g.getAuthority()));
        if (!ok) {
            throw new ApiException(ErrorCode.FORBIDDEN, message);
        }
    }

    private static String cut(String v) {
        return v == null ? null : v.length() > 160 ? v.substring(0, 160) : v;
    }
}
