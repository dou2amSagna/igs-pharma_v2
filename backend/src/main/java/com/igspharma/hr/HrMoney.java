package com.igspharma.hr;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.finance.TreasuryService;
import com.igspharma.hr.domain.MoneySource;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.PosEnums.CashMovementType;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Argent versé au personnel (avances, épargne remise, salaires, organismes) : sortie d'espèces de la caisse ouverte de
 * l'utilisateur, retrait sur un compte de trésorerie, ou paiement hors caisse (Wave, Orange Money du gérant) simplement
 * enregistré. L'annulation contre-passe l'opération.
 */
@Service
@RequiredArgsConstructor
public class HrMoney {

    /** Où l'argent est sorti : source, compte, session de caisse. */
    public record Out(MoneySource source, UUID bankAccountId, UUID sessionId) {
    }

    private final TreasuryService treasury;
    private final CashSessionService cashSessions;
    private final CashSessionRepository sessions;

    /** {@code account} : "CASH" (caisse ouverte), "OTHER" (hors caisse) ou l'identifiant d'un compte de trésorerie. */
    public Out pay(String account, long amount, LocalDate date, String label) {
        if (amount <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant invalide");
        }
        if (account == null || account.isBlank() || "OTHER".equals(account)) {
            return new Out(MoneySource.OTHER, null, null);
        }
        if ("CASH".equals(account)) {
            SellerContext me = SellerContext.current(null);
            CashSession s = sessions.findByCashierIdAndStatus(me.userId(), SessionStatus.OPEN)
                    .orElseThrow(() -> new ApiException(ErrorCode.CASH_SESSION_REQUIRED));
            cashSessions.addMovement(s.getId(), new CashSessionService.MovementRequest(CashMovementType.CASH_OUT, amount,
                    cut("[RH] " + label)), me);
            return new Out(MoneySource.CASH_REGISTER, null, s.getId());
        }
        UUID id = parse(account);
        treasury.hrMovement(id, date, -amount, cut(label));
        return new Out(MoneySource.BANK, id, null);
    }

    /** Contre-passation : remise en caisse (si la session est encore ouverte) ou versement sur le compte. */
    public void cancel(MoneySource source, UUID bankAccountId, UUID sessionId, long amount, String label) {
        if (source == null || source == MoneySource.OTHER) {
            return;
        }
        if (source == MoneySource.CASH_REGISTER) {
            CashSession s = sessionId == null ? null : sessions.findById(sessionId).orElse(null);
            if (s == null || s.getStatus() != SessionStatus.OPEN) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        "La caisse d'où l'argent est sorti est clôturée : remettez les espèces par une entrée de caisse.");
            }
            cashSessions.addMovement(s.getId(), new CashSessionService.MovementRequest(CashMovementType.CASH_IN, amount,
                    cut("Annulation : " + label)), SellerContext.current(null));
            return;
        }
        treasury.hrMovement(bankAccountId, LocalDate.now(), amount, cut("Annulation : " + label));
    }

    private static UUID parse(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Compte de trésorerie invalide");
        }
    }

    private static String cut(String s) {
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
