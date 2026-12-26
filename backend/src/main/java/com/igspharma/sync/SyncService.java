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
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReadingService;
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
import jakarta.validation.constraints.PositiveOrZero;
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
    static final String PERM_SESSION = "cash:session";

    /** Codes rejetés (données invalides) ; toute autre erreur métier est un conflit à résoudre. */
    static final Set<ErrorCode> REJECTIONS = Set.of(ErrorCode.VALIDATION_FAILED, ErrorCode.NOT_FOUND);

    public record CountsPayload(@NotNull UUID campaignId,
                                @NotEmpty @Size(max = 500) List<InventoryService.@Valid CountRequest> lines) {
    }

    /** Caisse ouverte pendant une coupure : équipe et fond compté par coupure. */
    public record SessionOpenPayload(@Size(max = 20) String team,
                                     @NotNull List<CashSessionService.@Valid CountLineRequest> counts) {
    }

    /**
     * Caisse clôturée pendant une coupure : soit une caisse du serveur ({@code sessionId}), soit une caisse ouverte
     * elle aussi pendant la coupure ({@code openOperation} = clientUuid de son opération d'ouverture).
     */
    public record SessionClosePayload(UUID sessionId, UUID openOperation,
                                      @NotNull List<CashSessionService.@Valid CountLineRequest> counts,
                                      List<ReadingService.@Valid ReadingRequest> readings,
                                      @Size(max = 500) String differenceReason, @Size(max = 1000) String notes,
                                      Boolean floatIncluded, @PositiveOrZero Long floatSetAside) {
    }

    public record OperationRequest(
            @NotNull UUID clientUuid,
            @NotNull Type type,
            @Size(max = 40) String offlineNumber,
            Instant offlineAt,
            SaleDtos.SaleRequest sale,
            CountsPayload counts,
            @Valid SessionOpenPayload sessionOpen,
            @Valid SessionClosePayload sessionClose) {
    }

    /** Contenu d'une opération, selon son type. */
    record Content(SaleDtos.SaleRequest sale, CountsPayload counts, SessionOpenPayload open, SessionClosePayload close) {
        static Content of(OperationRequest op) {
            return new Content(op.sale(), op.counts(), op.sessionOpen(), op.sessionClose());
        }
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
    private final CashSessionService cashSessions;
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
        Content content = Content.of(op);
        o.setPayload(payload(content));
        return execute(o, content, seller, true);
    }

    /** Exécute l'opération ; en cas d'échec, l'enregistre en conflit ou en rejet dans une transaction séparée. */
    private OperationResult execute(SyncOperation o, Content c, SellerContext seller, boolean guarded) {
        try {
            SyncOperation applied = new TransactionTemplate(txManager).execute(s -> {
                idempotency.lock("sync", o.getClientUuid());
                validate(o.getType(), c);
                if (guarded) {
                    checkOfflineAge(o.getOfflineAt());
                }
                switch (o.getType()) {
                    case SALE -> applySale(o, c.sale(), seller, guarded);
                    case INVENTORY_COUNTS -> applyCounts(o, c.counts(), seller);
                    case CASH_SESSION_OPEN -> applyOpen(o, c.open(), seller);
                    case CASH_SESSION_CLOSE -> applyClose(o, c.close(), seller);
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
        // vente faite hors ligne : gardée à son heure réelle (rapports du jour, ordonnancier, historique du stock)
        SaleDtos.SaleResponse sale = sales.complete(req, seller, o.getOfflineAt());
        if (o.getOfflineNumber() != null || o.getOfflineAt() != null) {
            jdbc.update("update sales set offline_number = ?, offline_at = ? where id = ?", o.getOfflineNumber(),
                    o.getOfflineAt() == null ? null : java.sql.Timestamp.from(o.getOfflineAt()), sale.id());
        }
        if (o.getOfflineAt() != null) {
            // paiements, mouvements de compte (tiers payant, crédit) et sorties de stock datés comme la vente ; écrits
            // d'abord en base (JPA les garde en mémoire jusqu'à la fin de la transaction)
            operations.flush();
            jdbc.update("update sale_payments p set created_at = s.completed_at from sales s where s.id = ? and p.sale_id = s.id", sale.id());
            jdbc.update("update account_movements m set created_at = s.completed_at from sales s where s.id = ? and m.sale_id = s.id", sale.id());
            jdbc.update("update stock_movements m set created_at = s.completed_at from sales s where s.id = ?"
                    + " and m.reference_type = 'SALE' and m.reference_id = s.number", sale.id());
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

    /**
     * Caisse ouverte pendant la coupure : créée à son heure réelle ; les ventes de la coupure, rejouées ensuite dans
     * l'ordre du journal, s'y rattachent. Refusée (conflit) si le caissier a déjà une caisse ouverte sur le serveur.
     */
    private void applyOpen(SyncOperation o, SessionOpenPayload p, SellerContext seller) {
        if (!seller.has(PERM_SESSION)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit d'ouvrir une caisse requis pour synchroniser une ouverture");
        }
        CashSessionService.SessionResponse s = cashSessions.openOffline(
                new CashSessionService.OpenRequest(p.team(), seller.deviceId(), p.counts()), seller, o.getOfflineAt(),
                o.getOfflineNumber());
        o.setResultId(s.id());
        o.setResultNumber(s.number());
    }

    /** Caisse clôturée pendant la coupure : jamais bloquée par un relevé ou un écart (motif noté, titulaire prévenu). */
    private void applyClose(SyncOperation o, SessionClosePayload p, SellerContext seller) {
        if (!seller.has(PERM_SESSION) && !seller.has(PERM_VALIDATE)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit de clôturer une caisse requis pour synchroniser une clôture");
        }
        UUID sessionId = p.sessionId();
        if (sessionId == null) {
            if (p.openOperation() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Caisse à clôturer non précisée");
            }
            sessionId = operations.findByClientUuid(p.openOperation())
                    .filter(x -> x.getStatus() == Status.APPLIED && x.getResultId() != null)
                    .map(SyncOperation::getResultId)
                    .orElseThrow(() -> new ApiException(ErrorCode.CASH_SESSION_STATE, "Caisse ouverte pendant la coupure"
                            + " non enregistrée : clôturez la caisse depuis Caisse & sessions"));
        }
        CashSessionService.SessionResponse s = cashSessions.closeOffline(sessionId, new CashSessionService.CloseRequest(
                p.counts(), p.readings(), p.differenceReason(), p.notes(), p.floatIncluded(), p.floatSetAside()), seller,
                o.getOfflineAt());
        o.setResultId(s.id());
        o.setResultNumber(s.number());
    }

    private void validate(Type type, Content c) {
        Object target = switch (type) {
            case SALE -> c.sale();
            case INVENTORY_COUNTS -> c.counts();
            case CASH_SESSION_OPEN -> c.open();
            case CASH_SESSION_CLOSE -> c.close();
        };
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
        Content content = new Content(sale, counts, convert(o.getPayload().get("sessionOpen"), SessionOpenPayload.class),
                convert(o.getPayload().get("sessionClose"), SessionClosePayload.class));
        o.setAttempts(o.getAttempts() + 1);
        o.setPayload(payload(content));
        SellerContext author = o.getUserId().equals(actor.userId()) ? actor : sellerOf(o.getUserId(), o.getDeviceId());
        OperationResult r = execute(o, content, author, !manager);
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

    private Map<String, Object> payload(Content c) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        if (c.sale() != null) {
            out.put("sale", mapper.convertValue(c.sale(), new TypeReference<Map<String, Object>>() { }));
        }
        if (c.counts() != null) {
            out.put("counts", mapper.convertValue(c.counts(), new TypeReference<Map<String, Object>>() { }));
        }
        if (c.open() != null) {
            out.put("sessionOpen", mapper.convertValue(c.open(), new TypeReference<Map<String, Object>>() { }));
        }
        if (c.close() != null) {
            out.put("sessionClose", mapper.convertValue(c.close(), new TypeReference<Map<String, Object>>() { }));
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
