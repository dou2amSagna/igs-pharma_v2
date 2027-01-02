package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleLine;
import com.igspharma.pos.domain.SaleLineRepository;
import com.igspharma.pos.domain.SalePayment;
import com.igspharma.pos.domain.SalePaymentRepository;
import com.igspharma.pos.domain.SaleRepository;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Correction d'une vente encaissée, y compris après la clôture de sa caisse, pour expliquer un écart : article oublié
 * (ligne ajoutée), article compté en trop (ligne retirée), mauvaise quantité. Motif obligatoire, titulaire prévenu.
 * <ul>
 *     <li>qui : le titulaire (droit cash:validate), toute vente ; le caissier, les ventes de sa caisse tant qu'elle est
 *     ouverte (sans changer le prix d'un article ajouté sans le droit « Modifier les prix », ni porter une différence à
 *     crédit au-delà du plafond du client sans le droit « Crédit clients ») ;</li>
 *     <li>stock : la quantité retirée revient sur ses lots d'origine, la quantité ajoutée sort en FEFO (au-delà du stock
 *     du logiciel, le manque passe en négatif comme « Vendre quand même ») ; rien pour une vente hors visa ;</li>
 *     <li>montants : prix de la ligne gardé, remise au prorata de la quantité, part du tiers payant recalculée ;</li>
 *     <li>paiement : la différence est portée sur le mode choisi (espèces par défaut), crédit client sur le compte ;</li>
 *     <li>caisse : l'attendu et l'écart de la session clôturée sont recalculés, la correction est tracée dans son
 *     résumé ; l'historique est gardé sur la vente (qui, quand, motif, lignes avant / après).</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class SaleCorrectionService {

    @Schema(description = "Ligne existante : nouvelle quantité (0 = ligne retirée)")
    public record LineChange(@NotNull UUID saleLineId, @Min(0) int quantity) {
    }

    @Schema(description = "Ligne ajoutée : article, boîte ou détail, quantité, prix (défaut : prix catalogue)")
    public record LineAdd(@NotNull UUID productId, @NotNull SaleMode mode, @Positive int quantity, @Min(0) Long unitPrice) {
    }

    @Schema(description = "Correction d'une vente : lignes modifiées et ajoutées, motif, mode de paiement de la différence")
    public record CorrectionRequest(List<@Valid LineChange> lines, List<@Valid LineAdd> added,
                                    @NotBlank @Size(max = 300) String reason,
                                    @Schema(description = "Mode de la différence : CASH (défaut), WAVE, ORANGE_MONEY, CARD, CREDIT…")
                                    String paymentMethod) {
    }

    @Schema(description = "Vente corrigée et effet sur la caisse")
    public record CorrectionResponse(SaleDtos.SaleResponse sale, long totalBefore, long totalAfter, long difference,
                                     String paymentMethod, UUID sessionId, String sessionNumber, String sessionStatus,
                                     Long expectedCash, Long countedCash, Long cashDifference, Long previousCashDifference) {
    }

    private final SaleRepository sales;
    private final SaleLineRepository lines;
    private final SalePaymentRepository payments;
    private final CashSessionRepository sessions;
    private final ProductRepository products;
    private final BatchRepository batches;
    private final StockService stock;
    private final AccountService accounts;
    private final PaymentMethodService paymentMethods;
    private final CashSessionService cash;
    private final SaleService saleService;
    private final AuditService audit;
    private final OwnerAlertService ownerAlerts;
    private final JdbcTemplate jdbc;

    @Transactional
    public CorrectionResponse correct(UUID saleId, CorrectionRequest req, SellerContext seller) {
        Sale s = saleService.load(saleId);
        if (s.getStatus() != SaleStatus.COMPLETED || s.getKind() == SaleKind.QUOTE) {
            throw new ApiException(ErrorCode.SALE_STATE, "Seule une vente encaissée se corrige (annulée ou proforma : non)");
        }
        CashSession session = s.getSessionId() == null ? null : sessions.findById(s.getSessionId()).orElse(null);
        // le vendeur corrige ses ventes (et celui qui a ouvert la caisse, toutes) tant qu'elle est ouverte ; au-delà, le titulaire
        boolean owner = seller.has(PERM_OWNER);
        if (!owner && !ownOpenSale(s, session, seller)) {
            throw new ApiException(ErrorCode.FORBIDDEN, session != null && session.getStatus() != SessionStatus.OPEN
                    ? "Caisse " + session.getNumber() + " clôturée : la correction de cette vente revient au titulaire (droit « Valider les caisses »)"
                    : "Vous corrigez vos ventes tant que la caisse est ouverte ; celle-ci, faite par un autre vendeur, revient à la personne qui a ouvert la caisse ou au titulaire (droit « Valider les caisses »)");
        }
        List<LineChange> changes = req.lines() == null ? List.of() : req.lines();
        List<LineAdd> added = req.added() == null ? List.of() : req.added();
        PaymentMethod method = method(req.paymentMethod());
        List<SaleLine> current = lines.findBySaleIdOrderByLineNo(saleId);
        Map<UUID, SaleLine> byId = current.stream().collect(Collectors.toMap(SaleLine::getId, Function.identity()));
        boolean tracked = s.getKind() == SaleKind.SALE;
        String ref = s.getNumber() + " (correction)";
        List<Map<String, Object>> log = new ArrayList<>();
        long totalBefore = s.getTotal();
        long patientBefore = s.getPatientAmount();

        // 1. lignes existantes : quantité changée ou ligne retirée
        for (LineChange c : changes) {
            SaleLine l = byId.get(c.saleLineId());
            if (l == null) {
                throw ApiException.notFound("Ligne de vente");
            }
            int from = l.getQuantity();
            int to = c.quantity();
            if (to == from) {
                continue;
            }
            if (to < l.getReturnedQty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "« " + l.getLabel() + " » : " + l.getReturnedQty()
                        + " déjà rendu(s) par un avoir, la quantité ne peut pas descendre en dessous");
            }
            if (to == 0 && inRxRegister(l.getId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "« " + l.getLabel()
                        + " » est inscrit à l'ordonnancier : laissez au moins 1 ou faites un avoir");
            }
            Product p = l.getProductId() == null ? null : products.findById(l.getProductId()).orElse(null);
            if (tracked && p != null && p.isTrackStock()) {
                batches.lockByProductFefo(p.getId());
                if (to < from) {
                    giveBack(p, l, from - to, ref);
                } else {
                    take(p, l, to - from, ref);
                }
            }
            long discount = from == 0 ? 0 : Math.round((double) l.getDiscountAmount() * to / from);
            l.setDiscountAmount(discount);
            l.setQuantity(to);
            l.refreshStockAfter();
            l.setLineTotal(l.getUnitPrice() * to - discount);
            if (!(tracked && p != null && p.isTrackStock()) && p != null) {
                l.setUnitCost(SaleMode.valueOf(l.getMode()) == SaleMode.UNIT ? p.unitCost() : p.getPurchasePriceBox());
            }
            log.add(change(l.getLabel(), l.getMode(), from, to, l.getUnitPrice()));
            if (to == 0) {
                lines.delete(l);
                current.remove(l);
            } else {
                lines.save(l);
            }
        }

        // 2. lignes ajoutées (article oublié au passage en caisse)
        int no = current.stream().mapToInt(SaleLine::getLineNo).max().orElse(0);
        for (LineAdd a : added) {
            Product p = products.findById(a.productId()).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
            if (p.getStatus() != ProductStatus.ACTIVE) {
                throw new ApiException(ErrorCode.PRODUCT_INACTIVE, "Article inactif : " + p.getName());
            }
            if (p.isUnitSetupRequired()) {
                throw new ApiException(ErrorCode.PRODUCT_UNIT_SETUP_REQUIRED, "« " + p.getName()
                        + " » : indiquez le nombre d'unités par boîte sur la fiche article avant de l'ajouter");
            }
            long catalog;
            if (a.mode() == SaleMode.UNIT) {
                if (!p.isRetailEnabled() || p.getRetailPrice() == null) {
                    throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED, "Vente au détail non activée : " + p.getName());
                }
                catalog = p.getRetailPrice();
            } else {
                catalog = p.getSalePriceBox();
            }
            SaleLine l = new SaleLine();
            l.setId(UUID.randomUUID());
            l.setSaleId(s.getId());
            l.setLineNo(++no);
            l.setProductId(p.getId());
            l.setMode(a.mode().name());
            l.setLabel(a.mode() == SaleMode.UNIT && p.getRetailUnitLabel() != null
                    ? p.getName() + " (" + p.getRetailUnitLabel() + ")" : p.getName());
            l.setVatRate(p.getVatRate());
            l.setRxRequired(p.isRxRequired());
            long price = a.unitPrice() == null ? catalog : a.unitPrice();
            if (price != catalog && !owner && !seller.has(SaleService.PERM_PRICE)) {
                throw new ApiException(ErrorCode.FORBIDDEN, "« " + p.getName() + " » : prix catalogue seulement, la modification du prix "
                        + "est réservée au droit « Modifier les prix »");
            }
            if (price != catalog) {
                l.setListPrice(catalog);
                l.setPriceNote(session != null && session.getStatus() == SessionStatus.OPEN ? "Correction de la vente" : "Correction après clôture");
            }
            l.setUnitPrice(price);
            l.setQuantity(a.quantity());
            l.setDiscountAmount(0);
            l.setLineTotal(price * a.quantity());
            if (tracked && p.isTrackStock()) {
                int before = batches.lockByProductFefo(p.getId()).stream().mapToInt(b -> b.totalUnits(p.effectiveUnitsPerBox())).sum();
                l.setQuantity(0);
                take(p, l, a.quantity(), ref);
                l.setQuantity(a.quantity());
                l.stockSeen(before, p.effectiveUnitsPerBox());
            } else {
                l.setUnitCost(a.mode() == SaleMode.UNIT ? p.unitCost() : p.getPurchasePriceBox());
            }
            lines.save(l);
            current.add(l);
            s.setRxRequired(s.isRxRequired() || p.isRxRequired());
            log.add(change(l.getLabel(), l.getMode(), 0, a.quantity(), price));
        }
        if (log.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune modification à enregistrer");
        }
        if (current.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Une vente garde au moins une ligne : pour tout retirer, annulez-la ou faites un avoir");
        }

        // 3. totaux de la vente
        long subtotal = current.stream().mapToLong(l -> l.getUnitPrice() * l.getQuantity()).sum();
        long total = current.stream().mapToLong(SaleLine::getLineTotal).sum();
        // part du tiers payant : sur les lignes prises en charge, au taux de la vente (comme à l'encaissement)
        long covered = current.stream().filter(l -> SaleService.payerCovered(l.getProductId() == null ? null
                : products.findById(l.getProductId()).orElse(null))).mapToLong(SaleLine::getLineTotal).sum();
        long payer = s.getCoveragePct() == null || s.getPayerId() == null ? 0
                : Math.min(total, BigDecimal.valueOf(covered).multiply(s.getCoveragePct()).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValue());
        long payerBefore = s.getPayerAmount();
        s.setSubtotal(subtotal);
        s.setTotal(total);
        s.setDiscountTotal(subtotal - total);
        s.setPayerAmount(payer);
        s.setPatientAmount(total - payer);
        s.setPaidAmount(total - payer);
        s.setCostTotal(current.stream().mapToLong(l -> l.getUnitCost() * l.getQuantity()).sum());

        // 4. paiements : la différence côté patient sur le mode choisi, la part du tiers payant suit
        long diff = s.getPatientAmount() - patientBefore;
        UUID sessionId = session == null ? null : session.getId();
        Map<PaymentMethod, PaymentMethodService.MethodSetting> settings = paymentMethods.current();
        List<SalePayment> paid = new ArrayList<>(payments.findBySaleId(saleId));
        if (diff != 0) {
            if (method == PaymentMethod.CREDIT && s.getCustomerId() == null) {
                throw new ApiException(ErrorCode.CUSTOMER_REQUIRED, "Différence à crédit : la vente doit avoir un client enregistré");
            }
            // caissier : à crédit dans la limite du plafond accordé au client, comme à la vente
            if (method == PaymentMethod.CREDIT && diff > 0 && !owner && !seller.has(SaleService.PERM_CREDIT)) {
                long limit = accounts.loadCustomer(s.getCustomerId()).getCreditLimit();
                if (limit <= 0 || accounts.balance(AccountType.CUSTOMER, s.getCustomerId()) + diff > limit) {
                    throw new ApiException(ErrorCode.CREDIT_LIMIT, "Différence à crédit au-delà du plafond du client : encaissez-la "
                            + "ou demandez au titulaire (droit « Crédit clients »)");
                }
            }
            adjustPayments(s, paid, method, diff, settings);
            if (method == PaymentMethod.CREDIT && diff > 0) {
                accounts.movement(AccountType.CUSTOMER, s.getCustomerId(), AccountMovementType.CHARGE, diff,
                        PaymentMethod.CREDIT.name(), null, s.getId(), sessionId, "Correction " + s.getNumber());
            }
        }
        long payerDiff = payer - payerBefore;
        if (payerDiff != 0) {
            SalePayment tp = paid.stream().filter(p -> p.getMethod() == PaymentMethod.THIRD_PARTY).findFirst().orElse(null);
            if (tp != null) {
                if (payer <= 0) {
                    payments.delete(tp);
                } else {
                    tp.setAmount(payer);
                    payments.save(tp);
                }
                accounts.movement(AccountType.PAYER, s.getPayerId(), payerDiff > 0 ? AccountMovementType.CHARGE
                        : AccountMovementType.CREDIT, Math.abs(payerDiff), PaymentMethod.THIRD_PARTY.name(), null, s.getId(),
                        sessionId, "Correction " + s.getNumber());
            }
        }

        // 5. historique sur la vente
        String by = seller.name();
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", Instant.now().toString());
        entry.put("by", by);
        entry.put("reason", req.reason().trim());
        entry.put("paymentMethod", method.name());
        entry.put("totalBefore", totalBefore);
        entry.put("totalAfter", total);
        entry.put("difference", diff);
        entry.put("sessionStatus", session == null ? null : session.getStatus().name());
        entry.put("changes", log);
        List<Map<String, Object>> hist = new ArrayList<>(s.getCorrections() == null ? List.of() : s.getCorrections());
        hist.add(entry);
        s.setCorrections(hist);
        sales.save(s);

        // 6. caisse clôturée : attendu et écart recalculés, correction tracée dans le résumé
        Long previousGap = session == null ? null : session.getCashDifference();
        if (session != null && session.getStatus() != SessionStatus.OPEN && session.getExpectedCash() != null) {
            recompute(session, s, diff, method, req.reason().trim(), by);
        }

        audit.record("SALE_CORRECTED", "Sale", s.getId(), Map.of("number", s.getNumber(), "reason", req.reason().trim(),
                "totalBefore", totalBefore, "totalAfter", total, "difference", diff, "paymentMethod", method.name(),
                "session", session == null ? "" : session.getNumber(), "changes", log));
        String detail = log.stream().map(m -> m.get("label") + " " + m.get("from") + " → " + m.get("to"))
                .collect(Collectors.joining("\n"));
        ownerAlerts.alert("SALE_CORRECTED", "Vente corrigée · " + s.getNumber(),
                by + " : " + OwnerAlertService.money(totalBefore) + " → " + OwnerAlertService.money(total) + " (" + req.reason().trim() + ")",
                "/shifts", "✏️ " + ownerAlerts.pharmacyName() + "\nVente " + s.getNumber() + " corrigée par " + by
                        + (session == null ? "" : " (caisse " + session.getNumber() + ")") + "\n" + detail
                        + "\nTotal " + OwnerAlertService.money(totalBefore) + " → " + OwnerAlertService.money(total)
                        + "\nMotif : " + req.reason().trim(),
                seller.userId(), "Sale", s.getId().toString());

        CashSession after = session == null ? null : sessions.findById(session.getId()).orElse(session);
        return new CorrectionResponse(saleService.get(s.getId()), totalBefore, total, diff, method.name(),
                after == null ? null : after.getId(), after == null ? null : after.getNumber(),
                after == null ? null : after.getStatus().name(), after == null ? null : after.getExpectedCash(),
                after == null ? null : after.getCountedCash(), after == null ? null : after.getCashDifference(), previousGap);
    }

    /** Droit du titulaire : corriger toute vente, y compris après la clôture de sa caisse. */
    static final String PERM_OWNER = "cash:validate";

    /** Caisse encore ouverte, et vente faite par l'utilisateur ou dans la caisse qu'il a ouverte. */
    private static boolean ownOpenSale(Sale s, CashSession session, SellerContext seller) {
        return session != null && session.getStatus() == SessionStatus.OPEN
                && (seller.userId().equals(s.getCashierId()) || seller.userId().equals(session.getCashierId()));
    }

    /** Mode de la différence : un moyen d'encaissement (ou crédit client), jamais la part du tiers payant. */
    private PaymentMethod method(String raw) {
        if (raw == null || raw.isBlank()) {
            return PaymentMethod.CASH;
        }
        try {
            PaymentMethod m = PaymentMethod.valueOf(raw.trim().toUpperCase());
            if (m != PaymentMethod.THIRD_PARTY) {
                return m;
            }
        } catch (IllegalArgumentException e) {
            // message ci-dessous
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mode de paiement invalide : " + raw);
    }

    /**
     * Différence positive : ajoutée au paiement du mode choisi (créé au besoin). Négative : retirée d'abord de ce mode,
     * puis des autres modes encaissés (du plus gros au plus petit) ; un paiement ramené à zéro est supprimé.
     */
    private void adjustPayments(Sale s, List<SalePayment> paid, PaymentMethod method, long diff,
                                Map<PaymentMethod, PaymentMethodService.MethodSetting> settings) {
        if (diff > 0) {
            SalePayment p = paid.stream().filter(x -> x.getMethod() == method).findFirst().orElse(null);
            if (p == null) {
                p = new SalePayment();
                p.setId(UUID.randomUUID());
                p.setSaleId(s.getId());
                p.setMethod(method);
                p.setAmount(0);
                p.setReference("Correction");
                paid.add(p);
            }
            p.setAmount(p.getAmount() + diff);
            p.setFeeAmount(PaymentMethodService.fee(settings.get(method), p.getAmount()));
            payments.save(p);
            return;
        }
        long left = -diff;
        List<SalePayment> order = new ArrayList<>(paid.stream().filter(x -> x.getMethod() != PaymentMethod.THIRD_PARTY).toList());
        order.sort(Comparator.comparing((SalePayment x) -> x.getMethod() != method).thenComparing(SalePayment::getAmount,
                Comparator.reverseOrder()));
        for (SalePayment p : order) {
            if (left == 0) {
                break;
            }
            long take = Math.min(left, p.getAmount());
            left -= take;
            if (p.getMethod() == PaymentMethod.CREDIT && s.getCustomerId() != null) {
                // part à crédit réduite : le compte du client est diminué d'autant
                accounts.movement(AccountType.CUSTOMER, s.getCustomerId(), AccountMovementType.CREDIT, take,
                        PaymentMethod.CREDIT.name(), null, s.getId(), s.getSessionId(), "Correction " + s.getNumber());
            }
            if (p.getAmount() - take <= 0) {
                payments.delete(p);
                paid.remove(p);
            } else {
                p.setAmount(p.getAmount() - take);
                p.setFeeAmount(PaymentMethodService.fee(settings.get(p.getMethod()), p.getAmount()));
                payments.save(p);
            }
        }
    }

    /** Sortie FEFO de la quantité ajoutée sur la ligne ; le coût de la ligne suit ses lots. */
    private void take(Product p, SaleLine l, int quantity, String ref) {
        boolean unit = SaleMode.valueOf(l.getMode()) == SaleMode.UNIT;
        List<Batch> locked = batches.lockByProductFefo(p.getId());
        List<StockService.Taken> taken = stock.removeFefo(p, locked, unit ? 0 : quantity, unit ? quantity : 0,
                MovementType.SALE, "SALE_CORRECTION", null, "SALE", ref, LocalDate.now(), true);
        List<SaleLine.Allocation> allocs = new ArrayList<>(l.getAllocations() == null ? List.of() : l.getAllocations());
        long cost = l.getUnitCost() * l.getQuantity();
        for (StockService.Taken t : taken) {
            allocs.add(new SaleLine.Allocation(t.batchId(), t.lotNumber(), t.expiryDate(), t.boxes(), t.units(),
                    t.boxesOpened(), t.outOfStock()));
            cost += t.boxes() * t.boxCost() + Math.round((double) t.units() * t.boxCost() / p.effectiveUnitsPerBox());
        }
        l.setAllocations(allocs);
        int qty = l.getQuantity() + quantity;
        l.setUnitCost(qty == 0 ? 0 : Math.round((double) cost / qty));
    }

    /** Remise en stock de la quantité retirée, sur les lots d'origine (les derniers sortis d'abord). */
    private void giveBack(Product p, SaleLine l, int quantity, String ref) {
        boolean unit = SaleMode.valueOf(l.getMode()) == SaleMode.UNIT;
        List<SaleLine.Allocation> allocs = new ArrayList<>(l.getAllocations() == null ? List.of() : l.getAllocations());
        int remaining = quantity;
        for (int i = allocs.size() - 1; i >= 0 && remaining > 0; i--) {
            SaleLine.Allocation a = allocs.get(i);
            int available = unit ? a.units() : a.boxes();
            int back = Math.min(available, remaining);
            if (back <= 0) {
                continue;
            }
            stock.restore(p, a.batchId(), a.lotNumber(), a.expiryDate(), unit ? 0 : back, unit ? back : 0,
                    MovementType.RETURN, "SALE_CORRECTION", "SALE", ref);
            remaining -= back;
            int left = available - back;
            if (left == 0) {
                allocs.remove(i);
            } else {
                allocs.set(i, new SaleLine.Allocation(a.batchId(), a.lotNumber(), a.expiryDate(), unit ? a.boxes() : left,
                        unit ? left : a.units(), a.boxesOpened(), a.outOfStock()));
            }
        }
        l.setAllocations(allocs);
    }

    private void recompute(CashSession session, Sale s, long diff, PaymentMethod method, String reason, String by) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("what", "SALE");
        c.put("sale", s.getNumber());
        c.put("difference", diff);
        c.put("method", method.name());
        c.put("reason", reason);
        c.put("by", by);
        cash.recomputeClosed(session, c);
    }

    private boolean inRxRegister(UUID saleLineId) {
        Integer n = jdbc.queryForObject("select count(*) from rx_register_entries where sale_line_id = ?", Integer.class, saleLineId);
        return n != null && n > 0;
    }

    private static Map<String, Object> change(String label, String mode, int from, int to, long unitPrice) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("mode", mode);
        m.put("from", from);
        m.put("to", to);
        m.put("unitPrice", unitPrice);
        return m;
    }
}
