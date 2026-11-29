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

import java.time.Instant;
import java.util.UUID;

/** Paiement d'une vente (plusieurs modes possibles : paiement fractionné). */
@Getter
@Setter
@Entity
@Table(name = "sale_payments")
public class SalePayment extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID saleId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.PaymentMethod method;
    @Column(nullable = false)
    private long amount;
    private String reference;
    /** Frais retenus par l'opérateur (à la charge de la pharmacie). */
    @Column(nullable = false)
    private long feeAmount;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
}
