package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationService;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.pos.domain.AccountMovement;
import com.igspharma.pos.domain.AccountMovementRepository;
import com.igspharma.pos.domain.CashCount;
import com.igspharma.pos.domain.CashCountRepository;
import com.igspharma.pos.domain.CashMovement;
import com.igspharma.pos.domain.CashMovementRepository;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.CreditNote;
import com.igspharma.pos.domain.CreditNoteRepository;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.CashMovementType;
import com.igspharma.pos.domain.PosEnums.CountKind;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SalePayment;
import com.igspharma.pos.domain.SalePaymentRepository;
import com.igspharma.pos.domain.SaleRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Sessions de caisse : ouverture avec comptage des billets et pièces, entrées / sorties d'espèces,
 * clôture (comptage, relevés obligatoires, montant théorique, écart), validation par le titulaire.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CashSessionService {

    /** Écart (en valeur absolue) à partir duquel le titulaire est alerté. */
    public static final long GAP_ALERT_THRESHOLD = 500;

    public record CountLineRequest(@NotNull UUID denominationId, @Min(0) int quantity) {
    }

    @Schema(description = "Ouverture : comptage du fond de caisse par coupure")
    public record OpenRequest(@Size(max = 20) @Schema(example = "MATIN") String team, UUID deviceId,
                              @NotNull List<@Valid CountLineRequest> counts) {
    }

    public record MovementRequest(@NotNull CashMovementType type, @Positive long amount,
                                  @NotBlank @Size(max = 300) String reason) {
    }

    /**
     * Clôture : comptage, relevés (températures, Woyofal…), justification de l'écart. Deux usages selon les
     * pharmacies : tout l'argent du tiroir est compté (fond compris, par défaut), ou le fond de départ est mis de
     * côté avant de compter la recette seule (floatIncluded = false) : le fond mis de côté est alors ajouté au
     * comptage pour le calcul de l'écart.
     */
    @Schema(description = "Clôture : comptage, relevés, justification de l'écart, fond compris ou mis de côté")
    public record CloseRequest(@NotNull List<@Valid CountLineRequest> counts,
                               @Valid List<ReadingService.ReadingRequest> readings,
                               @Size(max = 500) String differenceReason, @Size(max = 1000) String notes,
                               @Schema(description = "Le comptage inclut le fond de caisse (défaut : oui)") Boolean floatIncluded,
                               @jakarta.validation.constraints.PositiveOrZero @jakarta.validation.constraints.Max(100_000_000_000L)
                               @Schema(description = "Fond mis de côté, non compté (défaut : fond de départ)") Long floatSetAside) {
        public CloseRequest(List<CountLineRequest> counts, List<ReadingService.ReadingRequest> readings,
                            String differenceReason, String notes) {
            this(counts, readings, differenceReason, notes, null, null);
        }
    }

    public record SessionResponse(UUID id, String number, String team, UUID cashierId, String cashierName,
                                  SessionStatus status, Instant openedAt, Instant closedAt, Instant validatedAt,
                                  String validatedBy, long openingFloat, Long expectedCash, Long countedCash,
                                  Long cashDifference, String differenceReason, String notes,
                                  Map<String, Object> summary) {
    }

    public record CountResponse(CountKind kind, long total, List<CashCount.Line> lines, String countedBy,
                                Instant countedAt) {
    }

    public record MovementResponse(UUID id, CashMovementType type, long amount, String reason, String userName,
                                   Instant createdAt) {
    }

    @Schema(description = "Rapport de caisse")
    public record ReportResponse(SessionResponse session, List<CountResponse> counts, List<MovementResponse> movements,
                                 List<ReadingService.ReadingResponse> readings, Map<String, Object> live) {
    }

    private final CashSessionRepository sessions;
    private final CashCountRepository counts;
    private final CashMovementRepository movements;
    private final SaleRepository sales;
    private final SalePaymentRepository payments;
    private final CreditNoteRepository creditNotes;
    private final AccountMovementRepository accountMovements;
    private final TenantDenominationRepository tenantDenominations;
    private final UserRepository users;
    private final ReadingService readings;
    private final DocumentNumberService numbers;
    private final NotificationService notifications;
    private final AuditService audit;
    private final com.igspharma.common.persistence.IdempotencyLocks locks;
    private final com.igspharma.notification.OwnerAlertService ownerAlerts;
    /** Contrôles de stock vérifiés par la caisse : écarts restants transmis au titulaire à sa fermeture. */
    private final org.springframework.beans.factory.ObjectProvider<com.igspharma.stock.StockControlService> stockControls;

    @Transactional
    public SessionResponse open(OpenRequest req, SellerContext seller) {
        return doOpen(req, seller, null, null);
    }

    /**
     * Caisse ouverte pendant une coupure, rejouée au retour du réseau (synchronisation) : heure réelle
     * d'ouverture et numéro provisoire du poste gardés ; les ventes de la coupure, rejouées ensuite, s'y rattachent.
     */
    @Transactional
    public SessionResponse openOffline(OpenRequest req, SellerContext seller, Instant openedAt, String offlineNumber) {
        return doOpen(req, seller, openedAt == null ? Instant.now() : openedAt, offlineNumber);
    }

    private SessionResponse doOpen(OpenRequest req, SellerContext seller, Instant openedAt, String offlineNumber) {
        // une seule caisse ouverte par pharmacie ; deux ouvertures simultanées passent l'une après l'autre
        locks.lock("cash-session-open", TenantContext.requireTenantId());
        List<CashSession> open = sessions.findByStatusOrderByOpenedAt(SessionStatus.OPEN);
        if (!open.isEmpty()) {
            CashSession o = open.get(open.size() - 1);
            throw new ApiException(ErrorCode.CASH_SESSION_ALREADY_OPEN, "La caisse " + o.getNumber() + " est déjà ouverte par "
                    + o.getCashierName() + " depuis le " + ownerAlerts.dateTime(o.getOpenedAt())
                    + ". Clôturez-la avant d'en ouvrir une nouvelle ; en attendant, vendez directement dans cette caisse.",
                    GlobalExceptionHandler.details("sessionId", o.getId(), "number", o.getNumber(), "cashierName",
                            String.valueOf(o.getCashierName())));
        }
        boolean offline = openedAt != null;
        Instant at = offline ? openedAt : Instant.now();
        CashSession s = new CashSession();
        s.setNumber(numbers.next(DocumentNumberService.DocType.SH));
        s.setTeam(req.team() == null ? null : req.team().toUpperCase());
        s.setCashierId(seller.userId());
        s.setCashierName(seller.name());
        s.setDeviceId(req.deviceId() != null ? req.deviceId() : seller.deviceId());
        s.setOpenedAt(at);
        s.setOfflineNumber(offlineNumber);
        CashCount count = buildCount(req.counts(), CountKind.OPENING);
        s.setOpeningFloat(count.getTotal());
        sessions.save(s);
        count.setSessionId(s.getId());
        counts.save(count);
        audit.record("CASH_SESSION_OPENED", "CashSession", s.getId(), Map.of("number", s.getNumber(),
                "openingFloat", s.getOpeningFloat(), "team", String.valueOf(s.getTeam()),
                "offlineNumber", String.valueOf(offlineNumber)));
        String during = offline ? " pendant une coupure d'internet" : "";
        // WhatsApp automatique au titulaire (modèle igs_caisse_ouverte, en arrière-plan)
        ownerAlerts.alert("CASH_SESSION_OPENED", null, null, null,
                com.igspharma.whatsapp.WaTemplates.msg(com.igspharma.whatsapp.WaTemplates.CASH_OPENED, ownerAlerts.pharmacyName(),
                        s.getNumber(), seller.name(), ownerAlerts.dateTime(at) + during,
                        s.getTeam() == null ? "non précisée" : teamLabel(s.getTeam()).toLowerCase(java.util.Locale.FRENCH),
                        com.igspharma.notification.OwnerAlertService.money(s.getOpeningFloat())),
                seller.userId(), "CashSession", s.getId().toString(), null, null);
        // e-mail au titulaire pour chaque ouverture (archive de la pharmacie, même s'il ouvre lui-même)
        ownerAlerts.email("CASH_SESSION_OPENED", "Ouverture de la caisse " + s.getNumber() + " · " + ownerAlerts.pharmacyName(),
                com.igspharma.notification.MailTemplates.card(ownerAlerts.pharmacyName(), "Caisse " + s.getNumber() + " ouverte")
                        .para(seller.name() + " a ouvert une caisse" + during
                                + (offline ? " (enregistrée au retour du réseau, n° provisoire " + offlineNumber + ")." : "."))
                        .row("Caisse", s.getNumber())
                        .row("Ouverte par", seller.name())
                        .row("Le", ownerAlerts.dateTime(at))
                        .row("Équipe", s.getTeam() == null ? null : teamLabel(s.getTeam()))
                        .row("Fond de caisse", com.igspharma.notification.OwnerAlertService.money(s.getOpeningFloat()))
                        .button("Suivre les caisses", ownerAlerts.link("/shifts"))
                        .html(), List.of(), "CashSession", s.getId().toString());
        return toResponse(s);
    }

    /** Caisse en cours de la pharmacie, ouverte par l'utilisateur ou par un collègue. */
    @Transactional(readOnly = true)
    public SessionResponse current(SellerContext seller) {
        return sessions.findCurrent(seller.userId()).map(this::toResponse)
                .orElseThrow(() -> new ApiException(ErrorCode.CASH_SESSION_REQUIRED));
    }

    @Transactional
    public MovementResponse addMovement(UUID sessionId, MovementRequest req, SellerContext seller) {
        CashSession s = load(sessionId);
        // caisse commune : tout vendeur y note une entrée ou une sortie, à son nom
        requireOpen(s);
        if (req.type() == CashMovementType.CASH_OUT && req.amount() > expectedCash(s)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Sortie supérieure aux espèces théoriques en caisse");
        }
        CashMovement m = new CashMovement();
        m.setId(UUID.randomUUID());
        m.setSessionId(s.getId());
        m.setType(req.type());
        m.setAmount(req.amount());
        m.setReason(req.reason());
        m.setUserName(seller.name());
        movements.save(m);
        audit.record("CASH_" + req.type().name(), "CashSession", s.getId(), Map.of("amount", req.amount(),
                "reason", req.reason()));
        return new MovementResponse(m.getId(), m.getType(), m.getAmount(), m.getReason(), m.getUserName(), m.getCreatedAt());
    }

    /** Motif d'écart d'une clôture faite pendant une coupure : le caissier n'a pas pu voir l'attendu du serveur. */
    public static final String OFFLINE_GAP_REASON = "Clôture faite pendant une coupure d'internet : écart calculé au retour du réseau";

    /** Clôture : la caisse ne peut être clôturée que par son caissier (ou un titulaire via cash:validate). */
    @Transactional
    public SessionResponse close(UUID sessionId, CloseRequest req, SellerContext seller) {
        return doClose(sessionId, req, seller, null);
    }

    /**
     * Clôture faite pendant une coupure, rejouée au retour du réseau : la caisse est déjà fermée et l'argent
     * compté, elle n'est donc jamais refusée pour un relevé manquant ou un écart sans justification (le motif
     * {@link #OFFLINE_GAP_REASON} est noté, le titulaire vérifie l'écart comme d'habitude). Heure réelle gardée.
     */
    @Transactional
    public SessionResponse closeOffline(UUID sessionId, CloseRequest req, SellerContext seller, Instant closedAt) {
        return doClose(sessionId, req, seller, closedAt == null ? Instant.now() : closedAt);
    }

    private SessionResponse doClose(UUID sessionId, CloseRequest req, SellerContext seller, Instant closedAt) {
        boolean offline = closedAt != null;
        CashSession s = lock(sessionId);
        if (s.getStatus() != SessionStatus.OPEN) {
            throw new ApiException(ErrorCode.CASH_SESSION_STATE);
        }
        if (!s.getCashierId().equals(seller.userId()) && !seller.has("cash:validate")) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Seule la personne qui a ouvert cette caisse (" + s.getCashierName()
                    + ") ou le titulaire peut la clôturer");
        }
        List<ReadingService.ReadingRequest> given = req.readings() == null ? List.of() : req.readings();
        // hors ligne : le poste a demandé les relevés de sa copie ; un relevé manquant ne bloque plus une caisse fermée
        for (String code : offline ? List.<String>of() : readings.requiredAtClose()) {
            if (given.stream().noneMatch(r -> r.typeCode().equals(code))) {
                throw new ApiException(ErrorCode.READING_REQUIRED, "Relevé obligatoire manquant : " + code,
                        GlobalExceptionHandler.details("typeCode", code));
            }
        }
        CashCount closing = buildCount(req.counts(), CountKind.CLOSING);
        long expected = expectedCash(s);
        // fond mis de côté avant le comptage : ajouté au compté (espèces réellement en caisse à la clôture)
        boolean floatIncluded = !Boolean.FALSE.equals(req.floatIncluded());
        long setAside = floatIncluded ? 0 : (req.floatSetAside() == null ? s.getOpeningFloat() : req.floatSetAside());
        long counted = closing.getTotal() + setAside;
        long difference = counted - expected;
        String why = req.differenceReason() == null || req.differenceReason().isBlank() ? null : req.differenceReason();
        if (difference != 0 && why == null && offline) {
            why = OFFLINE_GAP_REASON;
        }
        if (difference != 0 && why == null) {
            throw new ApiException(ErrorCode.CASH_DIFFERENCE_REASON_REQUIRED, ErrorCode.CASH_DIFFERENCE_REASON_REQUIRED
                    .defaultMessage(), GlobalExceptionHandler.details("expected", expected, "counted", counted,
                    "difference", difference));
        }
        closing.setSessionId(s.getId());
        counts.save(closing);
        readings.record(given, s.getId());
        Map<String, Object> summary = summary(s);
        summary.put("expectedCash", expected);
        summary.put("countedCash", counted);
        summary.put("difference", difference);
        summary.put("floatIncluded", floatIncluded);
        summary.put("floatSetAside", setAside);
        summary.put("drawerCount", closing.getTotal());
        if (offline) {
            summary.put("closedOffline", true);
        }
        s.setSummary(summary);
        s.setExpectedCash(expected);
        s.setCountedCash(counted);
        s.setCashDifference(difference);
        s.setDifferenceReason(why);
        s.setNotes(req.notes());
        s.setStatus(SessionStatus.CLOSED);
        s.setClosedAt(offline ? closedAt : Instant.now());
        sessions.save(s);
        if (Math.abs(difference) >= GAP_ALERT_THRESHOLD) {
            for (User u : users.findAll()) {
                if (u.getStatus() == User.Status.ACTIVE && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()))) {
                    notifications.notifyUser(u.getId(), "CASH_GAP", "Écart de caisse " + s.getNumber(),
                            s.getCashierName() + " : écart de " + difference + " (" + why + ")",
                            "/caisse/sessions/" + s.getId());
                }
            }
        }
        // le rapport de clôture complet part en PDF joint ; le message n'en garde que l'essentiel
        ownerAlerts.alert("CASH_SESSION_CLOSED", null, null, null, closeReport(s, summary, counted, difference, why),
                seller.userId(), "CashSession", s.getId().toString(),
                com.igspharma.whatsapp.WhatsAppAttachments.CASH_REPORT, s.getId().toString());
        closeEmail(s, summary, expected, counted, difference, why);
        confirmStockControls(s.getId());
        audit.record("CASH_SESSION_CLOSED", "CashSession", s.getId(), Map.of("number", s.getNumber(),
                "expected", expected, "counted", counted, "difference", difference, "floatIncluded", floatIncluded,
                "floatSetAside", setAside, "offline", offline));
        return toResponse(s);
    }

    /** Fermeture d'une caisse restée ouverte (ouverte par erreur, oubli) : motif, espèces comptées si quelqu'un a compté. */
    public record ForceCloseRequest(@jakarta.validation.constraints.PositiveOrZero Long countedCash,
                                    @NotBlank @Size(max = 300) String reason) {
    }

    /**
     * Le titulaire (cash:validate) ferme une caisse restée ouverte, sans comptage ni relevés du caissier : sans espèces
     * comptées, l'attendu est repris (aucun écart, « non comptée » au résumé) ; sinon l'écart est calculé. Le caissier est
     * prévenu ; la caisse ne compte plus parmi les caisses ouvertes (contrôle de stock, ventes en cours).
     */
    @Transactional
    public SessionResponse forceClose(UUID sessionId, ForceCloseRequest req, SellerContext seller) {
        CashSession s = lock(sessionId);
        if (s.getStatus() != SessionStatus.OPEN) {
            throw new ApiException(ErrorCode.CASH_SESSION_STATE, "Cette caisse est déjà fermée");
        }
        if (!seller.has("cash:validate")) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Seul le titulaire peut fermer la caisse d'un autre utilisateur");
        }
        String reason = req.reason().trim();
        long expected = expectedCash(s);
        boolean counted = req.countedCash() != null;
        long cash = counted ? req.countedCash() : expected;
        long difference = cash - expected;
        Map<String, Object> summary = summary(s);
        summary.put("expectedCash", expected);
        summary.put("countedCash", cash);
        summary.put("difference", difference);
        summary.put("forcedClose", true);
        summary.put("forcedBy", seller.name());
        summary.put("forcedReason", reason);
        summary.put("countedUnknown", !counted);
        s.setSummary(summary);
        s.setExpectedCash(expected);
        s.setCountedCash(cash);
        s.setCashDifference(difference);
        s.setDifferenceReason("Fermée par " + seller.name() + " : " + reason + (counted ? "" : " (tiroir non compté)"));
        s.setStatus(SessionStatus.CLOSED);
        s.setClosedAt(Instant.now());
        sessions.save(s);
        if (!s.getCashierId().equals(seller.userId())) {
            notifications.notifyUser(s.getCashierId(), "CASH_SESSION_FORCE_CLOSED", "Caisse " + s.getNumber() + " fermée",
                    "Votre caisse restée ouverte a été fermée par " + seller.name() + " : " + reason, "/shifts");
        }
        confirmStockControls(s.getId());
        audit.record("CASH_SESSION_FORCE_CLOSED", "CashSession", s.getId(), Map.of("number", s.getNumber(),
                "cashier", s.getCashierName() == null ? "" : s.getCashierName(), "expected", expected, "counted", cash,
                "countedUnknown", !counted, "difference", difference, "reason", reason));
        return toResponse(s);
    }

    /**
     * Écarts des contrôles de stock vérifiés par cette caisse, non corrigés : transmis au titulaire (Écarts de stock).
     * <p>Étape annexe : elle passe après l'enregistrement de la fermeture, dans sa propre transaction, et une erreur y est
     * seulement journalisée. La fermeture d'une caisse ne dépend jamais d'elle (24/12/2026 : la production, sans la
     * migration V56, refusait toutes les clôtures à cette étape). Un contrôle resté en attente est repris à la fermeture
     * suivante d'une caisse de la pharmacie ; le titulaire voit déjà ses écarts dans Gestion des stocks.</p>
     */
    private void confirmStockControls(UUID sessionId) {
        com.igspharma.stock.StockControlService c = stockControls.getIfAvailable();
        if (c == null) {
            return;
        }
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            confirmQuietly(c, sessionId);
                        }
                    });
        } else {
            confirmQuietly(c, sessionId);
        }
    }

    private static void confirmQuietly(com.igspharma.stock.StockControlService c, UUID sessionId) {
        try {
            c.confirmForSession(sessionId);
        } catch (RuntimeException e) {
            log.error("Caisse {} fermée, mais écarts de stock non transmis au titulaire (repris à la prochaine fermeture)",
                    sessionId, e);
        }
    }

    /** Correction par le titulaire (fond d'ouverture ou comptage de clôture) : motif obligatoire, valeur d'origine gardée. */
    public record CorrectionRequest(@jakarta.validation.constraints.PositiveOrZero long amount,
                                    @NotBlank @Size(max = 300) String reason) {
    }

    /**
     * Corrige le comptage de clôture (erreur de saisie, billet retrouvé) : l'écart est recalculé, le comptage
     * du caissier reste dans le résumé et la correction est tracée. Une session validée doit être revue.
     */
    @Transactional
    public SessionResponse correctCount(UUID sessionId, CorrectionRequest req, SellerContext seller) {
        CashSession s = load(sessionId);
        if (s.getStatus() == SessionStatus.OPEN) {
            throw new ApiException(ErrorCode.CASH_SESSION_STATE, "Le comptage se corrige après la clôture");
        }
        long expected = s.getExpectedCash() == null ? 0 : s.getExpectedCash();
        long old = s.getCountedCash() == null ? 0 : s.getCountedCash();
        Map<String, Object> summary = new java.util.LinkedHashMap<>(s.getSummary() == null ? Map.of() : s.getSummary());
        summary.putIfAbsent("cashierCountedCash", old);
        summary.put("countedCash", req.amount());
        summary.put("difference", req.amount() - expected);
        addCorrection(summary, "COUNT", old, req.amount(), req.reason(), seller.name());
        s.setSummary(summary);
        s.setCountedCash(req.amount());
        s.setCashDifference(req.amount() - expected);
        sessions.save(s);
        audit.record("CASH_COUNT_CORRECTED", "CashSession", s.getId(), Map.of("number", s.getNumber(), "from", old,
                "to", req.amount(), "reason", req.reason()));
        return toResponse(s);
    }

    /** Corrige le fond d'ouverture : l'attendu suit (session clôturée : l'écart aussi). */
    @Transactional
    public SessionResponse correctOpening(UUID sessionId, CorrectionRequest req, SellerContext seller) {
        CashSession s = load(sessionId);
        long old = s.getOpeningFloat();
        long delta = req.amount() - old;
        s.setOpeningFloat(req.amount());
        Map<String, Object> summary = new java.util.LinkedHashMap<>(s.getSummary() == null ? Map.of() : s.getSummary());
        if (s.getStatus() != SessionStatus.OPEN && s.getExpectedCash() != null) {
            long expected = s.getExpectedCash() + delta;
            long counted = s.getCountedCash() == null ? 0 : s.getCountedCash();
            s.setExpectedCash(expected);
            s.setCashDifference(counted - expected);
            summary.put("expectedCash", expected);
            summary.put("difference", counted - expected);
        }
        summary.putIfAbsent("cashierOpeningFloat", old);
        summary.put("openingFloat", req.amount());
        addCorrection(summary, "OPENING", old, req.amount(), req.reason(), seller.name());
        s.setSummary(summary);
        sessions.save(s);
        audit.record("CASH_OPENING_CORRECTED", "CashSession", s.getId(), Map.of("number", s.getNumber(), "from", old,
                "to", req.amount(), "reason", req.reason()));
        return toResponse(s);
    }

    @SuppressWarnings("unchecked")
    private static void addCorrection(Map<String, Object> summary, String what, long from, long to, String reason, String by) {
        List<Object> list = new ArrayList<>(summary.get("corrections") instanceof List<?> l ? (List<Object>) l : List.of());
        Map<String, Object> c = new java.util.LinkedHashMap<>();
        c.put("what", what);
        c.put("from", from);
        c.put("to", to);
        c.put("reason", reason.trim());
        c.put("by", by);
        c.put("at", Instant.now().toString());
        list.add(c);
        summary.put("corrections", list);
    }

    @Transactional
    public SessionResponse validate(UUID sessionId, SellerContext seller) {
        CashSession s = load(sessionId);
        if (s.getStatus() != SessionStatus.CLOSED) {
            throw new ApiException(ErrorCode.CASH_SESSION_STATE, "Seule une session clôturée peut être validée");
        }
        s.setStatus(SessionStatus.VALIDATED);
        s.setValidatedAt(Instant.now());
        s.setValidatedBy(seller.name());
        sessions.save(s);
        audit.record("CASH_SESSION_VALIDATED", "CashSession", s.getId(), Map.of("number", s.getNumber()));
        return toResponse(s);
    }

    @Transactional(readOnly = true)
    public PageResponse<SessionResponse> search(SessionStatus status, Instant from, Instant to, Pageable pageable) {
        return PageResponse.of(sessions.search(status, from, to, pageable), this::toResponse);
    }

    @Transactional(readOnly = true)
    public ReportResponse report(UUID sessionId, SellerContext seller) {
        CashSession s = load(sessionId);
        if (!s.getCashierId().equals(seller.userId()) && !seller.has("cash:validate")) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Rapport réservé au caissier de la session et au titulaire");
        }
        Map<String, Object> live = s.getStatus() == SessionStatus.OPEN ? summary(s) : s.getSummary();
        if (s.getStatus() == SessionStatus.OPEN) {
            live.put("expectedCash", expectedCash(s));
        }
        return new ReportResponse(toResponse(s),
                counts.findBySessionId(s.getId()).stream().map(c -> new CountResponse(c.getKind(), c.getTotal(),
                        c.getLines(), c.getCountedBy(), c.getCountedAt())).toList(),
                movements.findBySessionIdOrderByCreatedAt(s.getId()).stream().map(m -> new MovementResponse(m.getId(),
                        m.getType(), m.getAmount(), m.getReason(), m.getUserName(), m.getCreatedAt())).toList(),
                readings.forSession(s.getId()), live);
    }

    // ============================================================ calculs

    /**
     * Espèces théoriques = fond + ventes en espèces + règlements de bons en espèces + entrées
     * - sorties - remboursements d'avoirs en espèces. (Les ventes annulées ne comptent pas.)
     */
    long expectedCash(CashSession s) {
        List<Sale> completed = sales.findBySessionId(s.getId()).stream()
                .filter(x -> x.getStatus() == SaleStatus.COMPLETED).toList();
        long cashSales = completed.isEmpty() ? 0 : payments.findBySaleIdIn(completed.stream().map(Sale::getId).toList())
                .stream().filter(p -> p.getMethod() == PaymentMethod.CASH).mapToLong(SalePayment::getAmount).sum();
        long cashCollected = accountMovements.findBySessionId(s.getId()).stream()
                .filter(m -> m.getType() == AccountMovementType.PAYMENT && "CASH".equals(m.getMethod()))
                .mapToLong(AccountMovement::getAmount).sum();
        long in = 0;
        long out = 0;
        for (CashMovement m : movements.findBySessionIdOrderByCreatedAt(s.getId())) {
            if (m.getType() == CashMovementType.CASH_IN) {
                in += m.getAmount();
            } else {
                out += m.getAmount();
            }
        }
        // seule la part rendue en espèces sort du tiroir (un avoir peut être réparti entre espèces et Wave…)
        long cashRefunds = creditNotes.findBySessionId(s.getId()).stream().mapToLong(c -> c.refundedBy("CASH")).sum();
        return s.getOpeningFloat() + cashSales + cashCollected + in - out - cashRefunds;
    }

    /**
     * E-mail de clôture au titulaire : chiffres clés de la caisse et rapport de clôture complet en PDF joint (produit au
     * moment de l'envoi, comme pour WhatsApp).
     */
    private void closeEmail(CashSession s, Map<String, Object> sum, long expected, long counted, long difference, String why) {
        long movesIn = ((Number) sum.getOrDefault("cashIn", 0L)).longValue();
        long movesOut = ((Number) sum.getOrDefault("cashOut", 0L)).longValue();
        var card = com.igspharma.notification.MailTemplates.card(ownerAlerts.pharmacyName(), "Caisse " + s.getNumber() + " clôturée")
                .para(s.getCashierName() + " a clôturé sa caisse. Le rapport de clôture complet est joint en PDF.")
                .row("Caisse", s.getNumber())
                .row("Caissier", s.getCashierName())
                .row("Équipe", s.getTeam() == null ? null : teamLabel(s.getTeam()))
                .row("Ouverture", ownerAlerts.dateTime(s.getOpenedAt()))
                .row("Clôture", ownerAlerts.dateTime(s.getClosedAt()))
                .row("Ventes", String.valueOf(sum.getOrDefault("salesCount", 0)))
                .row("Chiffre d'affaires", money(sum.get("revenue")))
                .row("Fond de caisse", com.igspharma.notification.OwnerAlertService.money(s.getOpeningFloat()))
                .row("Recette nette espèces", com.igspharma.notification.OwnerAlertService.money(
                        netTakings(counted, s.getOpeningFloat(), movesIn, movesOut)))
                .row("Espèces attendues", com.igspharma.notification.OwnerAlertService.money(expected))
                .row("Espèces comptées", com.igspharma.notification.OwnerAlertService.money(counted))
                .row("Écart", difference == 0 ? "Aucun" : (difference > 0 ? "+" : "")
                        + com.igspharma.notification.OwnerAlertService.money(difference));
        if (sum.get("byPaymentMethod") instanceof Map<?, ?> byMethod) {
            byMethod.forEach((k, v) -> card.row("Encaissé · " + methodLabel(String.valueOf(k)), money(v)));
        }
        if (difference != 0) {
            card.warn("Écart de caisse", (difference > 0 ? "Excédent de " : "Manque de ")
                    + com.igspharma.notification.OwnerAlertService.money(Math.abs(difference))
                    + (why == null || why.isBlank() ? "" : ". Motif donné : " + why.trim()));
        }
        card.button("Voir les caisses", ownerAlerts.link("/shifts"));
        ownerAlerts.email("CASH_SESSION_CLOSED", (difference == 0 ? "Clôture" : "Clôture avec écart") + " de la caisse "
                        + s.getNumber() + " · " + ownerAlerts.pharmacyName(), card.html(),
                List.of(com.igspharma.notification.NotificationService.Doc.rendered(
                        com.igspharma.whatsapp.WhatsAppAttachments.CASH_REPORT, s.getId().toString(),
                        "Cloture_caisse_" + s.getNumber() + ".pdf")),
                "CashSession", s.getId().toString());
    }

    private static String money(Object v) {
        return v instanceof Number n ? com.igspharma.notification.OwnerAlertService.money(n.longValue()) : null;
    }

    private static String teamLabel(String team) {
        return switch (team) {
            case "MATIN" -> "Matin";
            case "SOIR" -> "Soir";
            case "GARDE" -> "Garde";
            case "JOURNEE" -> "Journée";
            default -> team.charAt(0) + team.substring(1).toLowerCase(java.util.Locale.FRENCH);
        };
    }

    private static String methodLabel(String code) {
        return switch (code) {
            case "CASH" -> "espèces";
            case "WAVE" -> "Wave";
            case "ORANGE_MONEY", "OM" -> "Orange Money";
            case "FREE_MONEY" -> "Free Money";
            case "CARD" -> "carte";
            case "CHEQUE", "CHECK" -> "chèque";
            case "TRANSFER" -> "virement";
            case "CREDIT", "ACCOUNT" -> "crédit client";
            default -> code.toLowerCase(java.util.Locale.FRENCH).replace('_', ' ');
        };
    }

    /** Légende du message WhatsApp qui porte le PDF du rapport de clôture (le détail est dans le PDF). */
    /** Message de clôture au titulaire (modèle igs_caisse_cloturee, rapport de clôture en PDF joint). */
    private com.igspharma.whatsapp.WaTemplates.Msg closeReport(CashSession s, Map<String, Object> sum, long counted,
                                                               long difference, String why) {
        long movesIn = ((Number) sum.getOrDefault("cashIn", 0L)).longValue();
        long movesOut = ((Number) sum.getOrDefault("cashOut", 0L)).longValue();
        String gap = difference == 0 ? "aucun écart" : (difference > 0 ? "+" : "")
                + com.igspharma.notification.OwnerAlertService.money(difference)
                + (why == null || why.isBlank() ? "" : " (motif : " + why.trim() + ")");
        return com.igspharma.whatsapp.WaTemplates.msg(com.igspharma.whatsapp.WaTemplates.CASH_CLOSED, ownerAlerts.pharmacyName(),
                s.getNumber(), s.getCashierName(), ownerAlerts.dateTime(s.getClosedAt() == null ? Instant.now() : s.getClosedAt()),
                com.igspharma.notification.OwnerAlertService.money(netTakings(counted, s.getOpeningFloat(), movesIn, movesOut)), gap);
    }

    /**
     * Recette nette des ventes en espèces : espèces de clôture moins le fond de départ, retraits (coffre, dépenses)
     * rajoutés et apports retirés. Sur l'attendu, c'est ventes espèces + règlements - remboursements.
     */
    static long netTakings(long closingCash, long openingFloat, long cashIn, long cashOut) {
        return closingCash - openingFloat - cashIn + cashOut;
    }

    /**
     * Caisse clôturée : attendu et écart recalculés après une correction (vente corrigée, versement d'un client modifié
     * ou supprimé). La correction est gardée dans le résumé avec l'attendu avant / après.
     */
    @SuppressWarnings("unchecked")
    public void recomputeClosed(CashSession session, Map<String, Object> correction) {
        long expected = expectedCash(session);
        long counted = session.getCountedCash() == null ? 0 : session.getCountedCash();
        long oldExpected = session.getExpectedCash() == null ? expected : session.getExpectedCash();
        Map<String, Object> kept = session.getSummary() == null ? Map.of() : session.getSummary();
        Map<String, Object> summary = summary(session);
        // éléments de la clôture repris tels quels (comptage, fond, corrections précédentes, valeurs du caissier)
        for (String k : List.of("countedCash", "floatIncluded", "floatSetAside", "drawerCount", "corrections",
                "cashierCountedCash", "cashierOpeningFloat")) {
            if (kept.containsKey(k)) {
                summary.put(k, kept.get(k));
            }
        }
        summary.put("expectedCash", expected);
        summary.put("difference", counted - expected);
        List<Object> list = new ArrayList<>(summary.get("corrections") instanceof List<?> l ? (List<Object>) l : List.of());
        Map<String, Object> c = new LinkedHashMap<>(correction);
        c.put("from", oldExpected);
        c.put("to", expected);
        c.put("at", Instant.now().toString());
        list.add(c);
        summary.put("corrections", list);
        session.setSummary(summary);
        session.setExpectedCash(expected);
        session.setCashDifference(counted - expected);
        sessions.save(session);
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("number", session.getNumber());
        a.put("what", String.valueOf(correction.get("what")));
        if (correction.get("sale") != null) {
            a.put("sale", correction.get("sale"));
        }
        a.put("expectedBefore", oldExpected);
        a.put("expected", expected);
        a.put("difference", counted - expected);
        audit.record("CASH_SESSION_RECOMPUTED", "CashSession", session.getId(), a);
    }

    Map<String, Object> summary(CashSession s) {
        List<Sale> all = sales.findBySessionId(s.getId());
        List<Sale> completed = all.stream().filter(x -> x.getStatus() == SaleStatus.COMPLETED).toList();
        List<Sale> voided = all.stream().filter(x -> x.getStatus() == SaleStatus.VOIDED).toList();
        Map<UUID, List<SalePayment>> ps = completed.isEmpty() ? Map.of()
                : payments.findBySaleIdIn(completed.stream().map(Sale::getId).toList()).stream()
                .collect(Collectors.groupingBy(SalePayment::getSaleId));
        SaleDtos.TeamSummary sales = SaleService.summarize(s.getTeam() == null ? "SANS_EQUIPE" : s.getTeam(), completed, ps);
        Map<String, Long> collected = new LinkedHashMap<>();
        for (AccountMovement m : accountMovements.findBySessionId(s.getId())) {
            if (m.getType() == AccountMovementType.PAYMENT) {
                collected.merge(m.getMethod(), m.getAmount(), Long::sum);
            }
        }
        Map<String, Long> refunds = new LinkedHashMap<>();
        for (CreditNote c : creditNotes.findBySessionId(s.getId())) {
            c.refunds().forEach(r -> refunds.merge(r.method(), r.amount(), Long::sum));
        }
        long in = 0;
        long out = 0;
        for (CashMovement m : movements.findBySessionIdOrderByCreatedAt(s.getId())) {
            if (m.getType() == CashMovementType.CASH_IN) {
                in += m.getAmount();
            } else {
                out += m.getAmount();
            }
        }
        long margin = completed.stream().filter(x -> x.getKind() == SaleKind.SALE)
                .mapToLong(x -> x.getTotal() - x.getCostTotal()).sum();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("openingFloat", s.getOpeningFloat());
        m.put("salesCount", sales.sales());
        m.put("revenue", sales.revenue());
        m.put("averageBasket", sales.averageBasket());
        m.put("discounts", sales.discounts());
        m.put("byPaymentMethod", sales.byMethod());
        m.put("thirdPartyAmount", sales.payerAmount());
        m.put("creditGranted", sales.credit());
        m.put("visaSales", sales.visaSales());
        m.put("visaRevenue", sales.visaRevenue());
        m.put("grossMargin", margin);
        m.put("voidedCount", voided.size());
        m.put("voidedTotal", voided.stream().mapToLong(Sale::getTotal).sum());
        m.put("refunds", refunds);
        m.put("creditCollected", collected);
        m.put("cashIn", in);
        m.put("cashOut", out);
        m.put("bySeller", bySeller(completed));
        return m;
    }

    /** Ventes encaissées par chaque vendeur de la caisse (commune à la pharmacie), la plus grosse recette d'abord. */
    private static List<Map<String, Object>> bySeller(List<Sale> completed) {
        Map<String, List<Sale>> by = completed.stream().collect(Collectors.groupingBy(
                x -> x.getCashierName() == null ? "Non précisé" : x.getCashierName(), LinkedHashMap::new, Collectors.toList()));
        return by.entrySet().stream().map(e -> {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("name", e.getKey());
            x.put("sales", e.getValue().size());
            x.put("revenue", e.getValue().stream().mapToLong(Sale::getTotal).sum());
            return x;
        }).sorted(java.util.Comparator.comparingLong((Map<String, Object> x) -> (long) x.get("revenue")).reversed()).toList();
    }

    private CashCount buildCount(List<CountLineRequest> requests, CountKind kind) {
        Map<UUID, CurrencyDenomination> enabled = tenantDenominations.findEnabledForTenant(TenantContext.requireTenantId())
                .stream().collect(Collectors.toMap(CurrencyDenomination::getId, Function.identity()));
        List<CashCount.Line> out = new ArrayList<>();
        long total = 0;
        for (CountLineRequest r : requests) {
            CurrencyDenomination d = enabled.get(r.denominationId());
            if (d == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Coupure inconnue ou désactivée");
            }
            if (r.quantity() == 0) {
                continue;
            }
            long amount = d.getValue() * r.quantity();
            out.add(new CashCount.Line(d.getId(), d.getLabel(), d.getValue(), r.quantity(), amount));
            total += amount;
        }
        CashCount c = new CashCount();
        c.setId(UUID.randomUUID());
        c.setKind(kind);
        c.setLines(out);
        c.setTotal(total);
        c.setCountedBy(TenantContext.actorName());
        return c;
    }

    private static void requireOpen(CashSession s) {
        if (s.getStatus() != SessionStatus.OPEN) {
            throw new ApiException(ErrorCode.CASH_SESSION_STATE);
        }
    }

    /** Clôture : attend les ventes en cours d'enregistrement dans cette caisse (voir {@code holdOpen}). */
    private CashSession lock(UUID id) {
        return sessions.lockById(id).orElseThrow(() -> ApiException.notFound("Session de caisse"));
    }

    private CashSession load(UUID id) {
        return sessions.findById(id).orElseThrow(() -> ApiException.notFound("Session de caisse"));
    }

    private SessionResponse toResponse(CashSession s) {
        return new SessionResponse(s.getId(), s.getNumber(), s.getTeam(), s.getCashierId(), s.getCashierName(),
                s.getStatus(), s.getOpenedAt(), s.getClosedAt(), s.getValidatedAt(), s.getValidatedBy(),
                s.getOpeningFloat(), s.getExpectedCash(), s.getCountedCash(), s.getCashDifference(),
                s.getDifferenceReason(), s.getNotes(), s.getSummary());
    }
}
