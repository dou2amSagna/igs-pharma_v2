package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.pos.domain.AccountMovement;
import com.igspharma.pos.domain.AccountMovementRepository;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.Customer;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Crédits clients : ajustement du solde (oubli, erreur de saisie, geste commercial) et versements modifiés ou
 * supprimés. Un versement rattaché à une caisse clôturée la fait recalculer (attendu et écart) ; tout est tracé
 * (journal, historique de la caisse) et le titulaire est prévenu.
 */
@Service
@RequiredArgsConstructor
public class CustomerCreditCorrectionService {

    public record AdjustRequest(
            @io.swagger.v3.oas.annotations.media.Schema(description = "Montant signé : > 0 augmente la dette, < 0 la diminue")
            long amount,
            @NotBlank @Size(max = 300) String reason) {
    }

    public record PaymentUpdate(@Positive long amount, @NotNull PaymentMethod method, @Size(max = 100) String reference,
                                @Size(max = 300) String comment, @NotBlank @Size(max = 300) String reason) {
    }

    public record DeleteRequest(@NotBlank @Size(max = 300) String reason) {
    }

    private final AccountService accounts;
    private final AccountMovementRepository movements;
    private final CashSessionRepository sessions;
    private final CashSessionService cash;
    private final AuditService audit;
    private final OwnerAlertService ownerAlerts;

    @Transactional
    public AccountService.Statement adjust(UUID customerId, AdjustRequest req) {
        Customer c = accounts.loadCustomer(customerId);
        if (req.amount() == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le montant de l'ajustement");
        }
        String reason = req.reason().trim();
        accounts.movement(AccountType.CUSTOMER, customerId, AccountMovementType.ADJUSTMENT, req.amount(), null, null,
                null, null, "Ajustement : " + reason);
        audit.record("CUSTOMER_BALANCE_ADJUSTED", "CUSTOMER", customerId, Map.of("name", c.getName(),
                "amount", req.amount(), "reason", reason));
        notifyOwner("Ajustement du crédit de " + c.getName(), (req.amount() > 0 ? "Dette augmentée de " : "Dette diminuée de ")
                + OwnerAlertService.money(Math.abs(req.amount())) + " par " + TenantContext.actorName() + " : " + reason, customerId);
        return accounts.statement(AccountType.CUSTOMER, customerId);
    }

    @Transactional
    public AccountService.Statement updatePayment(UUID customerId, UUID movementId, PaymentUpdate req) {
        Customer c = accounts.loadCustomer(customerId);
        AccountMovement m = payment(customerId, movementId);
        if (req.method() == PaymentMethod.CREDIT || req.method() == PaymentMethod.THIRD_PARTY) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mode de règlement invalide");
        }
        if (req.method() == PaymentMethod.CASH && m.getSessionId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ce versement n'est rattaché à aucune caisse : pour le passer "
                    + "en espèces, supprimez-le puis enregistrez-le de nouveau avec votre caisse ouverte");
        }
        long before = m.getAmount();
        String methodBefore = m.getMethod();
        if (before == req.amount() && req.method().name().equals(methodBefore)
                && same(m.getReference(), req.reference()) && same(m.getComment(), req.comment())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune modification à enregistrer");
        }
        String reason = req.reason().trim();
        m.setAmount(req.amount());
        m.setMethod(req.method().name());
        m.setReference(blank(req.reference()));
        m.setComment(blank(req.comment()));
        movements.save(m);
        boolean cashTouched = "CASH".equals(methodBefore) || req.method() == PaymentMethod.CASH;
        String session = cashTouched ? recompute(m.getSessionId(), "PAYMENT_UPDATED", c, before, req.amount(), reason) : null;
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("name", c.getName());
        a.put("amountBefore", before);
        a.put("amount", req.amount());
        a.put("methodBefore", methodBefore == null ? "" : methodBefore);
        a.put("method", req.method().name());
        a.put("reason", reason);
        a.put("session", session == null ? "" : session);
        audit.record("CUSTOMER_PAYMENT_UPDATED", "CUSTOMER", customerId, a);
        notifyOwner("Versement modifié : " + c.getName(), OwnerAlertService.money(before) + " → " + OwnerAlertService.money(req.amount())
                + " par " + TenantContext.actorName() + " : " + reason + (session == null ? "" : " (caisse " + session + " recalculée)"), customerId);
        return accounts.statement(AccountType.CUSTOMER, customerId);
    }

    @Transactional
    public AccountService.Statement deletePayment(UUID customerId, UUID movementId, DeleteRequest req) {
        Customer c = accounts.loadCustomer(customerId);
        AccountMovement m = payment(customerId, movementId);
        String reason = req.reason().trim();
        long amount = m.getAmount();
        movements.delete(m);
        movements.flush();
        String session = "CASH".equals(m.getMethod()) ? recompute(m.getSessionId(), "PAYMENT_DELETED", c, amount, 0, reason) : null;
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("name", c.getName());
        a.put("amount", amount);
        a.put("method", m.getMethod() == null ? "" : m.getMethod());
        a.put("date", String.valueOf(m.getCreatedAt()));
        a.put("reference", m.getReference() == null ? "" : m.getReference());
        a.put("reason", reason);
        a.put("session", session == null ? "" : session);
        audit.record("CUSTOMER_PAYMENT_DELETED", "CUSTOMER", customerId, a);
        notifyOwner("Versement supprimé : " + c.getName(), OwnerAlertService.money(amount) + " supprimé par "
                + TenantContext.actorName() + " : " + reason + (session == null ? "" : " (caisse " + session + " recalculée)"), customerId);
        return accounts.statement(AccountType.CUSTOMER, customerId);
    }

    private AccountMovement payment(UUID customerId, UUID movementId) {
        AccountMovement m = movements.findById(movementId).orElseThrow(() -> ApiException.notFound("Versement"));
        if (m.getAccountType() != AccountType.CUSTOMER || !m.getAccountId().equals(customerId)) {
            throw ApiException.notFound("Versement");
        }
        if (m.getType() != AccountMovementType.PAYMENT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seuls les versements du client se modifient ici "
                    + "(une vente à crédit se corrige depuis la vente, un avoir depuis les avoirs)");
        }
        return m;
    }

    /** Caisse du versement clôturée : attendu et écart recalculés ; caisse ouverte : l'attendu suit tout seul. */
    private String recompute(UUID sessionId, String what, Customer c, long from, long to, String reason) {
        if (sessionId == null) {
            return null;
        }
        CashSession s = sessions.findById(sessionId).orElse(null);
        if (s == null || s.getStatus() == SessionStatus.OPEN || s.getExpectedCash() == null) {
            return null;
        }
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("what", what);
        e.put("customer", c.getName());
        e.put("difference", to - from);
        e.put("reason", reason);
        e.put("by", TenantContext.actorName());
        cash.recomputeClosed(s, e);
        return s.getNumber();
    }

    private void notifyOwner(String title, String body, UUID customerId) {
        ownerAlerts.alert("CUSTOMER_CREDIT_CORRECTED", title, body, "/customer-credits", null, TenantContext.actorId(),
                "CUSTOMER", customerId.toString());
    }

    private static boolean same(String a, String b) {
        return java.util.Objects.equals(blank(a), blank(b));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
