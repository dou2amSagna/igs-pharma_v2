package com.igspharma.commercial;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Données échangées par le module commercial (console › Commercial et Administration › Abonnement IGS Pharma). */
public final class CommercialModel {

    private CommercialModel() {
    }

    public enum Kind {
        QUOTE("PF", "Devis proforma"), INVOICE("FA", "Facture"), REMINDER("RL", "Relance de paiement"),
        FORMAL_NOTICE("MD", "Mise en demeure"), CONTRACT("CT", "Contrat d'abonnement");

        public final String prefix;
        public final String label;

        Kind(String prefix, String label) {
            this.prefix = prefix;
            this.label = label;
        }
    }

    /** Pharmacie destinataire (nouvelle pharmacie, ou fiche reprise de la pharmacie connectée). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Client(@Size(max = 160) String pharmacie, @Size(max = 160) String titulaire, @Size(max = 300) String adresse,
                         @Size(max = 100) String ville, @Size(max = 60) String tel, @Size(max = 160) String email,
                         @Size(max = 40) String ninea, @Size(max = 60) String rccm, @Size(max = 40) String code) {
        public static final Client EMPTY = new Client(null, null, null, null, null, null, null, null, null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FreeLine(@Size(max = 200) String label, @Min(1) @Max(1000) Integer q, @Min(0) Long pu) {
    }

    /**
     * Offre d'un devis ou d'une facture. {@code prixMateriel} : prix choisi pour un article à prix indicatif (croix de
     * pharmacie). {@code prixFormule} et {@code periode} : mensualité d'une pharmacie connectée (prix de son abonnement).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Offer(Boolean adhesion, Boolean inventaire, @Size(max = 10) String formule, @Min(0) @Max(36) Integer mois,
                        Map<String, @Min(0) @Max(50) Integer> materiel, Map<String, @Min(0) Long> prixMateriel,
                        List<@Valid FreeLine> libres, @Min(0) Long remise,
                        @DecimalMin("0") @DecimalMax("30") BigDecimal tva, @Min(1) @Max(365) Integer validite,
                        @Min(0) Long prixFormule, @Size(max = 80) String periode) {
    }

    public record Line(String label, String detail, int q, String unit, long pu) {
        public long amount() {
            return q * pu;
        }
    }

    public record Group(String group, List<Line> items) {
    }

    public record Totals(long sub, long remise, long ht, long tva, long ttc) {
    }

    /** Facture visée par une relance ou une mise en demeure (copie au moment du courrier). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InvoiceRef(UUID id, String number, LocalDate date, String object, long total, long paid) {
        public long rest() {
            return Math.max(0, total - paid);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Letter(List<InvoiceRef> invoices, UUID reminderId, String reminderNumber, LocalDate reminderDate,
                         int delayDays, String note) {
        public long rest() {
            return invoices == null ? 0 : invoices.stream().mapToLong(InvoiceRef::rest).sum();
        }
    }

    public record Payment(UUID id, long amount, LocalDate paidOn, String method, String reference, Instant createdAt,
                          String createdBy) {
    }

    public record Send(UUID id, String to, String subject, List<String> library, String sentBy, Instant createdAt,
                       String mailStatus) {
    }

    /** Document complet (console). {@code content} : offre, courrier ou réponses du contrat selon le type. */
    public record Document(UUID id, UUID tenantId, String tenantCode, Kind kind, String number, String status, String origin,
                           LocalDate issueDate, LocalDate dueDate, LocalDate periodStart, LocalDate periodEnd, UUID refId,
                           String refNumber, Client client, Map<String, Object> content, List<Group> lines,
                           CommercialSettings.Issuer issuer, String object, long subtotal, long discount, BigDecimal vatRate,
                           long vat, long total, long paid, String cancelReason, Instant sentAt, Instant createdAt,
                           String createdBy, List<Payment> payments, List<Send> sends) {
        public long rest() {
            return Math.max(0, total - paid);
        }
    }

    /** Ligne de liste. */
    public record Row(UUID id, UUID tenantId, String tenantCode, Kind kind, String number, String status, String origin,
                      LocalDate issueDate, LocalDate periodStart, String pharmacie, String email, String object, long total,
                      long paid, String refNumber, Instant sentAt, String createdBy, boolean overdue) {
    }

    // ------------------------------------------------------------------------------------------------- requêtes

    public record DocumentRequest(@NotNull Kind kind, UUID tenantId, @Valid Client client, LocalDate issueDate,
                                  @Size(max = 300) String object, @NotNull @Valid Offer offer) {
    }

    public record CancelRequest(@NotBlank @Size(max = 300) String reason) {
    }

    public record PaymentRequest(@Positive long amount, LocalDate paidOn, @NotBlank @Size(max = 30) String method,
                                 @Size(max = 120) String reference) {
    }

    public record MonthlyRequest(@NotBlank String period, @NotEmpty List<UUID> tenantIds) {
    }

    /** Paiement d'abonnement encaissé depuis Pharmacies › Abonnement : facture réglée créée, échéance prolongée. */
    public record SubscriptionPaymentRequest(@NotNull UUID tenantId, @Positive long amount, @Min(1) @Max(36) int months,
                                             @NotBlank @Size(max = 30) String method, @Size(max = 120) String reference,
                                             LocalDate paidOn) {
    }

    public record LetterRequest(@NotNull Kind kind, @NotEmpty List<UUID> invoiceIds, @Size(max = 1000) String note) {
    }

    /** Questionnaire du contrat : chaque réponse vide reste en pointillés sur le document. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContractAnswers(@Size(max = 160) String pharmacie, @Size(max = 160) String titulaire,
                                  @Size(max = 10) String exploitation, @Size(max = 160) String societe,
                                  @Size(max = 60) String arreteNumero, LocalDate arreteDate, @Size(max = 300) String adresse,
                                  @Size(max = 40) String ninea, @Size(max = 60) String rccm, @Size(max = 60) String tel,
                                  @Size(max = 160) String email, @Size(max = 30) String devisNumero,
                                  @Size(max = 10) String formule, Boolean inventaire, @Min(0) @Max(36) Integer mois,
                                  @Min(0) Long materielMontant, @Size(max = 160) String autreLibelle, @Min(0) Long autrePrix,
                                  @Min(0) @Max(100) Integer autreQte, @Min(0) Long remise, @Size(max = 12) String periodicite,
                                  LocalDate premiereEcheance, @Min(0) @Max(100) Integer postes,
                                  @Min(0) @Max(500) Integer utilisateurs, @Size(max = 160) String emailFacturation,
                                  @Min(0) @Max(365) Integer delaiMateriel, @Size(max = 80) String faitA, LocalDate faitLe,
                                  @Size(max = 200) String horaires, @Size(max = 120) String ancienLogiciel,
                                  List<@Size(max = 40) String> grossistes, LocalDate dateMiseEnService,
                                  LocalDate dateInventaire) {
    }

    public record ContractRequest(UUID tenantId, UUID quoteId, @NotNull @Valid ContractAnswers answers) {
    }

    /** E-mail : documents enregistrés et documents de la bibliothèque joints en PDF. */
    public record MailRequest(@NotEmpty List<@Email @NotBlank String> to, @NotBlank @Size(max = 300) String subject,
                              @NotBlank @Size(max = 8000) String body, List<UUID> documentIds, List<String> library,
                              UUID tenantId) {
    }

    public record MailDraft(List<String> to, String subject, String body, List<Attachment> attachments) {
    }

    public record Attachment(String key, String label, boolean checked) {
    }

    public record SettingsView(CommercialSettings.Issuer issuer, CommercialSettings.Prices prices, Map<String, Integer> next,
                               int year) {
    }

    public record SettingsRequest(@NotNull CommercialSettings.Issuer issuer, @NotNull CommercialSettings.Prices prices,
                                  Map<String, @Min(1) @Max(99999) Integer> next) {
    }

    public record MonthlyCandidate(UUID tenantId, String code, String name, String status, String plan, long fee,
                                   LocalDate paidUntil, String email, String invoiced, boolean covered) {
    }

    public record Dunning(List<Row> toRemind, List<Row> toNotice, List<Row> letters) {
    }

    public record LibraryItem(String key, String title, String description, String file) {
    }

    /** Document vu par la pharmacie (Administration › Abonnement IGS Pharma). */
    public record TenantDocument(UUID id, Kind kind, String number, String status, LocalDate issueDate, String object,
                                 long total, long paid, LocalDate periodStart, LocalDate periodEnd, String refNumber) {
    }
}
