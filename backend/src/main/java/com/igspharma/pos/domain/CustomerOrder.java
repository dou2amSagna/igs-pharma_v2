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

/** Commande client : produits à faire venir pour un patient, avec acompte versé sur son compte (avoir). */
@Getter
@Setter
@Entity
@Table(name = "customer_orders")
public class CustomerOrder extends TenantScoped {

    public enum Status { PENDING, AVAILABLE, NOTIFIED, COLLECTED, CANCELLED }

    /** Ligne : article, libellé, quantité (boîtes), prix de vente au moment de la commande. */
    public record Line(UUID productId, String name, int quantity, long unitPrice) {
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
}
