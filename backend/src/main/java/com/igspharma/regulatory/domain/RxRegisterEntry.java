package com.igspharma.regulatory.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Inscription à l'ordonnancier : un médicament sur liste délivré. Registre réglementaire : jamais modifié ni supprimé
 * (déclencheur en base) ; l'annulation de la vente est seulement marquée.
 */
@Getter
@Setter
@Entity
@Table(name = "rx_register_entries")
public class RxRegisterEntry extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private String registerNumber;
    @Column(nullable = false, updatable = false)
    private UUID saleId;
    @Column(nullable = false, updatable = false)
    private String saleNumber;
    @Column(nullable = false, updatable = false)
    private UUID saleLineId;
    @Column(nullable = false, updatable = false)
    private Instant dispensedAt;
    @Column(nullable = false, updatable = false)
    private String patientName;
    @Column(updatable = false)
    private String patientAddress;
    @Column(updatable = false)
    private UUID prescriberId;
    @Column(updatable = false)
    private String prescriberName;
    @Column(updatable = false)
    private String prescriberSpecialty;
    @Column(updatable = false)
    private LocalDate rxDate;
    @Column(updatable = false)
    private String rxReference;
    @Column(nullable = false, updatable = false)
    private UUID productId;
    @Column(nullable = false, updatable = false)
    private String productName;
    @Column(nullable = false, updatable = false)
    private String drugSchedule;
    @Column(nullable = false, updatable = false)
    private String mode;
    @Column(nullable = false, updatable = false)
    private int quantity;
    @Column(updatable = false)
    private String lotNumbers;
    @Column(nullable = false, updatable = false)
    private String dispensedBy;
    @Column(nullable = false)
    private boolean voided;
    private Instant voidedAt;
    private String voidReason;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
