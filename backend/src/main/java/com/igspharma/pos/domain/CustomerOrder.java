package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Commande client : produits à faire venir pour un patient, avec acompte versé sur son compte (avoir).
 * {@link Kind#AVOIR} : avoir client (produit manquant payé d'avance ou avec acompte), remis en une ou plusieurs fois.
 */
@Getter
@Setter
@Entity
@Table(name = "customer_orders")
public class CustomerOrder extends TenantScoped {

    public enum Status { PENDING, AVAILABLE, NOTIFIED, COLLECTED, CANCELLED }

    public enum Kind { ORDER, AVOIR }

    public enum Delivery { PICKUP, DELIVERY }

    /** Ligne : article, libellé, quantité (boîtes), prix de vente au moment de la commande, quantité déjà remise. */
    public record Line(UUID productId, String name, int quantity, long unitPrice, Integer served) {
        public Line(UUID productId, String name, int quantity, long unitPrice) {
            this(productId, name, quantity, unitPrice, 0);
        }

        public int servedQty() {
            return served == null ? 0 : served;
        }

        public int remaining() {
            return Math.max(0, quantity - servedQty());
        }
    }

    /**
     * Contact avec le client : how = WHATSAPP (message ouvert à la main), CALL, AUTO (envoi automatique), PAY (paiement),
     * SERVE (remise), ERROR ; ok = le client est prévenu que tout est disponible.
     */
    public record Contact(String how, String text, Instant at, String by, boolean ok) {
    }

    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private String number;
    @Column(nullable = false)
    private UUID customerId;
    @Column(nullable = false)
    private String customerName;
    private String phone;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Line> lines = new ArrayList<>();
    @Column(nullable = false)
    private long total;
    @Column(nullable = false)
    private long deposit;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    private UUID saleId;
    private Instant notifiedAt;
    private String notes;
    private String cancelReason;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(updatable = false)
    private String createdBy;
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind = Kind.ORDER;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Delivery delivery = Delivery.PICKUP;
    private String deliveryAddress;
    /** Moment où tout est devenu disponible (le client est à prévenir à partir de là). */
    private Instant readyAt;
    /** Dernier essai d'envoi automatique (un essai toutes les 6 heures au plus). */
    private Instant autoTriedAt;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Contact> contactLog = new ArrayList<>();
    /** Ventes de remise (un avoir peut être remis en plusieurs fois). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<UUID> saleIds = new ArrayList<>();
}
