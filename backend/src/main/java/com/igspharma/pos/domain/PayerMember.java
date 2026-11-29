package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Adhérent d'un tiers payant (taux de prise en charge propre éventuel). */
@Getter
@Setter
@Entity
@Table(name = "payer_members")
public class PayerMember extends TenantAuditedEntity {
    @Column(nullable = false)
    private UUID payerId;
    private UUID customerId;
    @Column(nullable = false)
    private String name;
    @Column(nullable = false)
    private String memberNumber;
    private String familyCode;
    @Column(name = "coverage_pct")
    private BigDecimal coveragePct;
    private LocalDate validUntil;
    @Column(nullable = false)
    private boolean active = true;
}
