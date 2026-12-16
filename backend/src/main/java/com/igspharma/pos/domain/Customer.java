package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Client (bons, moratoires, historique). */
@Getter
@Setter
@Entity
@Table(name = "customers")
public class Customer extends TenantAuditedEntity {
    private String code;
    @Column(nullable = false)
    private String name;
    private String phone;
    private String whatsapp;
    private String email;
    private String address;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.CustomerKind kind = PosEnums.CustomerKind.INDIVIDUAL;
    @Column(nullable = false)
    private long creditLimit;
    @Column(nullable = false)
    private boolean active = true;
    private String notes;
    /** Le client a demandé à ne plus recevoir de vœux ni d'annonces (STOP). */
    @Column(nullable = false)
    private boolean marketingOptOut;
    private java.time.Instant optOutAt;
}
