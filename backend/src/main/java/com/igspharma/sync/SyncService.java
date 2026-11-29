package com.igspharma.sync;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.persistence.IdempotencyLocks;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.Role;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.inventory.InventoryService;
import com.igspharma.notification.NotificationService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.sync.SyncOperation.Status;
import com.igspharma.sync.SyncOperation.Type;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Synchronisation des opérations réalisées hors ligne (§9.2). Chaque opération est rejouée dans sa
 * propre transaction, dans l'ordre d'envoi : succès, doublon (déjà reçue), conflit métier à résoudre
 * (stock, lot périmé, crédit, prix, session…) ou rejet (données invalides). Les conflits restent dans
 * le journal jusqu'à leur reprise ou leur abandon par un responsable.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncService {

    static final int MAX_BATCH = 100;
    static final String PERM_SELL = "pos:sell";
    static final String PERM_COUNT = "inventory:count";
    static final String PERM_VALIDATE = "cash:validate";

    /** Codes rejetés (données invalides) ; toute autre erreur métier est un conflit à résoudre. */
    static final Set<ErrorCode> REJECTIONS = Set.of(ErrorCode.VALIDATION_FAILED, ErrorCode.NOT_FOUND);

    public record CountsPayload(@NotNull UUID campaignId,
                                @NotEmpty @Size(max = 500) List<InventoryService.@Valid CountRequest> lines) {
    }

    public record OperationRequest(
            @NotNull UUID clientUuid,
            @NotNull Type type,
            @Size(max = 40) String offlineNumber,
            Instant offlineAt,
            SaleDtos.SaleRequest sale,
            CountsPayload counts) {
    }

    public record PushRequest(@NotEmpty @Size(max = MAX_BATCH) List<@NotNull OperationRequest> operations) {
    }

    public enum Outcome { APPLIED, DUPLICATE, CONFLICT, REJECTED, DISCARDED }

    public record OperationResult(UUID clientUuid, UUID operationId, Type type, Outcome outcome, String offlineNumber,
                                  UUID resultId, String number, String errorCode, String message) {
    }

    public record PushResponse(List<OperationResult> results, int applied, int conflicts, int rejected,
                               Instant serverTime) {
    }

    public record OperationResponse(UUID id, UUID clientUuid, Type type, Status status, String userName,
                                    String offlineNumber, Instant offlineAt, Instant receivedAt, int attempts,
                                    String errorCode, String errorMessage, UUID resultId, String resultNumber,
                                    String resolvedBy, Instant resolvedAt, String resolutionNote,
                                    Map<String, Object> payload) {
        static OperationResponse of(SyncOperation o) {
            return new OperationResponse(o.getId(), o.getClientUuid(), o.getType(), o.getStatus(), o.getUserName(),
                    o.getOfflineNumber(), o.getOfflineAt(), o.getReceivedAt(), o.getAttempts(), o.getErrorCode(),
                    o.getErrorMessage(), o.getResultId(), o.getResultNumber(), o.getResolvedBy(), o.getResolvedAt(),
                    o.getResolutionNote(), o.getPayload());
        }
    }

    public record RetryRequest(@Valid SaleDtos.SaleRequest sale, @Valid CountsPayload counts) {
    }

    public record DiscardRequest(@NotNull @Size(min = 3, max = 500) String reason) {
    }

    private final SyncOperationRepository operations;
    private final SaleService sales;
    private final InventoryService inventory;
    private final UserRepository users;
    private final TenantRepository tenants;
    private final PermissionResolver permissionResolver;
    private final NotificationService notifications;
    private final AuditService audit;
    private final IdempotencyLocks idempotency;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Validator validator;
    private final PlatformTransactionManager txManager;

    // ---------------------------------------------------------------------- envoi

    /** Rejoue les opérations dans l'ordre ; chacune est indépendante (sa propre transaction). */
    public PushResponse push(PushRequest req, SellerContext seller) {
        List<OperationResult> results = new ArrayList<>();
        for (OperationRequest op : req.operations()) {
            results.add(applyNew(op, seller));
        }
        long conflicts = results.stream().filter(r -> r.outcome() == Outcome.CONFLICT).count();
        if (conflicts > 0) {
            alertOwners(seller.name(), conflicts);
        }
        return new PushResponse(results, (int) results.stream().filter(r -> r.outcome() == Outcome.APPLIED).count(),
                (int) conflicts, (int) results.stream().filter(r -> r.outcome() == Outcome.REJECTED).count(),
                Instant.now());
    }

    private OperationResult applyNew(OperationRequest op, SellerContext seller) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        // Déjà reçue (renvoi de la file du poste) : résultat enregistré, sans rejouer
        SyncOperation known = tx.execute(s -> {
            idempotency.lock("sync", op.clientUuid());
            return operations.findByClientUuid(op.clientUuid()).orElse(null);
        });
        if (known != null) {
            return result(known, known.getStatus() == Status.APPLIED ? Outcome.DUPLICATE : outcome(known.getStatus()));
        }
        SyncOperation o = new SyncOperation();
        o.setId(UUID.randomUUID());
        o.setClientUuid(op.clientUuid());
        o.setType(op.type());
        o.setDeviceId(seller.deviceId());
        o.setUserId(seller.userId());
        o.setUserName(seller.name());
        o.setOfflineNumber(op.offlineNumber());
        o.setOfflineAt(op.offlineAt());
        o.setPayload(payload(op.sale(), op.counts()));
        return execute(o, op.sale(), op.counts(), seller, true);
    }

    /** Exécute l'opération ; en cas d'échec, l'enregistre en conflit ou en rejet dans une transaction séparée. */
    private OperationResult execute(SyncOperation o, SaleDtos.SaleRequest sale, CountsPayload counts,
                                    SellerContext seller, boolean guarded) {
        try {
            SyncOperation applied = new TransactionTemplate(txManager).execute(s -> {
                idempotency.lock("sync", o.getClientUuid());
                validate(o.getType(), sale, counts);
                if (guarded) {
                    checkOfflineAge(o.getOfflineAt());
                }
                switch (o.getType()) {
                    case SALE -> applySale(o, sale, seller, guarded);
                    case INVENTORY_COUNTS -> applyCounts(o, counts, seller);
                }
                o.setStatus(Status.APPLIED);
                o.setErrorCode(null);
                o.setErrorMessage(null);
                o.setUpdatedAt(Instant.now());
                return operations.save(o);
            });
            return result(applied, Outcome.APPLIED);
        } catch (ApiException e) {
            return fail(o, REJECTIONS.contains(e.code()) ? Status.REJECTED : Status.CONFLICT, e.code().name(), e.getMessage());
        } catch (RuntimeException e) {
            log.error("Synchronisation : opération {} en échec", o.getClientUuid(), e);
            return fail(o, Status.REJECTED, ErrorCode.INTERNAL_ERROR.name(), "Erreur inattendue : opération à vérifier");
        }
    }

    private OperationResult fail(SyncOperation o, Status status, String code, String message) {
        SyncOperation saved = new TransactionTemplate(txManager).execute(s -> {
            SyncOperation current = operations.findById(o.getId()).orElse(o);
            current.setStatus(status);
            current.setErrorCode(code);
            current.setErrorMessage(message == null ? null : message.substring(0, Math.min(message.length(), 1000)));
            current.setUpdatedAt(Instant.now());
            current.setPayload(o.getPayload());
            current.setAttempts(o.getAttempts());
            return operations.save(current);
        });
        return result(saved, outcome(status));
    }

    /** @param guarded false si un responsable reprend l'opération : plafond hors ligne levé */
    private void applySale(SyncOperation o, SaleDtos.SaleRequest req, SellerContext seller, boolean guarded) {
        if (!seller.has(PERM_SELL)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit de vente requis pour synchroniser une vente");
        }
        if (!o.getClientUuid().equals(req.clientUuid())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "clientUuid de la vente différent de celui de l'opération");
        }
        Long limit = maxOfflineAmount(seller.userId());
        if (limit != null && guarded) {
            long total = sales.preview(req).total();
            if (total > limit) {
                throw new ApiException(ErrorCode.OFFLINE_LIMIT, "Vente hors ligne de " + total + " au-delà du plafond de "
                        + limit + " : validation d'un responsable requise");
            }
        }
        SaleDtos.SaleResponse sale = sales.complete(req, seller);
        if (o.getOfflineNumber() != null || o.getOfflineAt() != null) {
            jdbc.update("update sales set offline_number = ?, offline_at = ? where id = ?", o.getOfflineNumber(),
                    o.getOfflineAt() == null ? null : java.sql.Timestamp.from(o.getOfflineAt()), sale.id());
        }
        o.setResultId(sale.id());
        o.setResultNumber(sale.number());
    }

    private void applyCounts(SyncOperation o, CountsPayload counts, SellerContext seller) {
        if (!seller.has(PERM_COUNT)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit de comptage requis pour synchroniser un inventaire");
        }
        InventoryService.CountsResponse r = inventory.addCounts(counts.campaignId(), counts.lines());
        o.setResultId(counts.campaignId());
        o.setResultNumber(r.accepted() + " comptage(s), " + r.duplicates() + " doublon(s)");
    }

    private void validate(Type type, SaleDtos.SaleRequest sale, CountsPayload counts) {
        Object target = type == Type.SALE ? sale : counts;
        if (target == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Contenu manquant pour une opération " + type);
        }
        Set<ConstraintViolation<Object>> violations = validator.validate(target);
        if (!violations.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, violations.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage()).sorted().collect(Collectors.joining(" ; ")));
        }
    }

    private void checkOfflineAge(Instant offlineAt) {
        if (offlineAt == null) {
            return;
        }
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        if (offlineAt.isBefore(Instant.now().minus(Duration.ofHours(t.getOfflineMaxHours())))) {
            throw new ApiException(ErrorCode.OFFLINE_TOO_OLD, "Opération réalisée hors ligne il y a plus de "
                    + t.getOfflineMaxHours() + " h : validation d'un responsable requise");
        }
    }

    /** Plafond de vente hors ligne : le plus favorable des profils vendeurs ; null = sans plafond. */
    Long maxOfflineAmount(UUID userId) {
        User u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        Long max = null;
        boolean any = false;
        for (Role r : u.getRoles()) {
            if (!r.getPermissions().contains(PERM_SELL)) {
                continue;
            }
            if (r.getMaxOfflineAmount() == null) {
                return null;
            }
            any = true;
            max = max == null ? r.getMaxOfflineAmount() : Math.max(max, r.getMaxOfflineAmount());
        }
        return any ? max : null;
    }

    // ---------------------------------------------------------------- résolution

    @Transactional(readOnly = true)
    public PageResponse<OperationResponse> list(Status status, boolean all, Pageable pageable) {
        UUID userId = all ? null : TenantContext.actorId();
        return PageResponse.of(operations.search(status, userId, pageable), OperationResponse::of);
    }

    /**
     * Reprise d'une opération en conflit, éventuellement corrigée (paiements, quantités, validation).
     * La vente reste attribuée au vendeur d'origine, dont la session de caisse doit être ouverte.
     * Un responsable ({@code cash:validate}) lève les contrôles d'ancienneté et de plafond hors ligne.
     */
    public OperationResult retry(UUID id, RetryRequest req, SellerContext actor) {
        SyncOperation o = new TransactionTemplate(txManager).execute(s -> load(id));
        if (o.getStatus() == Status.APPLIED || o.getStatus() == Status.DISCARDED) {
            throw new ApiException(ErrorCode.SYNC_STATE);
        }
        boolean manager = actor.has(PERM_VALIDATE);
        if (!manager && !o.getUserId().equals(actor.userId())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Reprise réservée à l'auteur de l'opération ou à un responsable");
        }
        SaleDtos.SaleRequest sale = req != null && req.sale() != null ? req.sale()
                : o.getType() == Type.SALE ? convert(o.getPayload().get("sale"), SaleDtos.SaleRequest.class) : null;
        CountsPayload counts = req != null && req.counts() != null ? req.counts()
                : o.getType() == Type.INVENTORY_COUNTS ? convert(o.getPayload().get("counts"), CountsPayload.class) : null;
        o.setAttempts(o.getAttempts() + 1);
        o.setPayload(payload(sale, counts));
        SellerContext author = o.getUserId().equals(actor.userId()) ? actor : sellerOf(o.getUserId(), o.getDeviceId());
        OperationResult r = execute(o, sale, counts, author, !manager);
        if (r.outcome() == Outcome.APPLIED) {
            new TransactionTemplate(txManager).executeWithoutResult(s -> {
                SyncOperation done = load(id);
                done.setResolvedAt(Instant.now());
                done.setResolvedBy(actor.name());
                done.setResolutionNote("Reprise (tentative " + done.getAttempts() + ")");
                operations.save(done);
                audit.record("SYNC_RETRIED", "SyncOperation", id, Map.of("type", done.getType().name(),
                        "number", String.valueOf(done.getResultNumber())));
            });
        }
        return r;
    }

    @Transactional
    public OperationResponse discard(UUID id, DiscardRequest req) {
        SyncOperation o = load(id);
        if (o.getStatus() == Status.APPLIED || o.getStatus() == Status.DISCARDED) {
            throw new ApiException(ErrorCode.SYNC_STATE);
        }
        o.setStatus(Status.DISCARDED);
        o.setResolvedAt(Instant.now());
        o.setResolvedBy(TenantContext.actorName());
        o.setResolutionNote(req.reason());
        o.setUpdatedAt(Instant.now());
        operations.save(o);
        audit.record("SYNC_DISCARDED", "SyncOperation", id, Map.of("type", o.getType().name(),
                "offlineNumber", String.valueOf(o.getOfflineNumber()), "reason", req.reason()));
        return OperationResponse.of(o);
    }

    private SyncOperation load(UUID id) {
        return operations.findById(id).orElseThrow(() -> ApiException.notFound("Opération de synchronisation"));
    }

    private SellerContext sellerOf(UUID userId, UUID deviceId) {
        return new TransactionTemplate(txManager).execute(s -> {
            User u = users.findById(userId).orElseThrow(() -> ApiException.notFound("Utilisateur"));
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", deviceId);
        });
    }

    private void alertOwners(String sellerName, long conflicts) {
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            for (User u : users.findAll()) {
                boolean owner = u.getStatus() == User.Status.ACTIVE
                        && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()));
                if (owner) {
                    notifications.notifyUser(u.getId(), "SYNC_CONFLICT", "Synchronisation : " + conflicts + " conflit(s)",
                            "Opérations hors ligne de " + sellerName + " à résoudre", "/synchronisation");
                }
            }
        });
    }

    // ------------------------------------------------------------------ outils

    private Map<String, Object> payload(SaleDtos.SaleRequest sale, CountsPayload counts) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        if (sale != null) {
            out.put("sale", mapper.convertValue(sale, new TypeReference<Map<String, Object>>() { }));
        }
        if (counts != null) {
            out.put("counts", mapper.convertValue(counts, new TypeReference<Map<String, Object>>() { }));
        }
        return out;
    }

    private <T> T convert(Object value, Class<T> type) {
        return value == null ? null : mapper.convertValue(value, type);
    }

    private static Outcome outcome(Status s) {
        return switch (s) {
            case APPLIED -> Outcome.APPLIED;
            case CONFLICT -> Outcome.CONFLICT;
            case REJECTED -> Outcome.REJECTED;
            case DISCARDED -> Outcome.DISCARDED;
        };
    }

    private static OperationResult result(SyncOperation o, Outcome outcome) {
        return new OperationResult(o.getClientUuid(), o.getId(), o.getType(), outcome, o.getOfflineNumber(),
                o.getResultId(), o.getResultNumber(), o.getErrorCode(), o.getErrorMessage());
    }
}
