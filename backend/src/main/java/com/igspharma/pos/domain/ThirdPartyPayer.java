package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** Tiers payant : IPM, assurance, mutuelle, entreprise. */
@Getter
@Setter
@Entity
@Table(name = "third_party_payers")
public class ThirdPartyPayer extends TenantAuditedEntity {
    @Column(nullable = false)
    private String name;
    private String shortName;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.PayerKind kind;
    @Column(name = "default_coverage_pct", nullable = false)
    private BigDecimal defaultCoveragePct = new BigDecimal("80");
    private String phone;
    private String email;
    private String address;
    @Column(nullable = false)
    private boolean active = true;
    /** Bordereau du mois écoulé établi et envoyé par e-mail le 1er du mois (voir PayerMonthEndJob). */
    @Column(name = "auto_monthly", nullable = false)
    private boolean autoMonthly;
}
