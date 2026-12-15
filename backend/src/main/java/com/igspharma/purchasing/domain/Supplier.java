package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Fournisseur de la pharmacie (lié au référentiel pour les formats d'échange et les codes). */
@Getter
@Setter
@Entity
@Table(name = "suppliers")
public class Supplier extends TenantAuditedEntity {
    private UUID globalSupplierId;
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String name;
    private String customerAccount;
    private String extranetUrl;
    private String phone;
    private String email;
    private String address;
    @Column(nullable = false)
    private int leadTimeDays = 1;
    @Column(nullable = false)
    private int paymentTermsDays = 30;
    @Column(nullable = false)
    private long minOrderAmount;
    @Column(nullable = false)
    private boolean active = true;
    private String notes;
    /** Fichier de bon de commande accepté par l'extranet du fournisseur : CSV, PDF ou BOTH. */
    @Column(nullable = false)
    private String orderFormat = "CSV";
}
