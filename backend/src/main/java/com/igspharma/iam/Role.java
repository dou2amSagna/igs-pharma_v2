package com.igspharma.iam;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

/** Profil d'une pharmacie. Ses droits ne sont modifiables que depuis la console. */
@Getter
@Setter
@Entity
@Table(name = "roles")
public class Role extends TenantAuditedEntity {
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String name;
    private String templateCode;
    @Column(name = "system_role", nullable = false)
    private boolean systemRole;
    private BigDecimal maxDiscountPct;
    private Long maxCreditAmount;
    private Long maxOfflineAmount;

    /** tenant_id des lignes de jointure : renseigné par défaut depuis le contexte de session PostgreSQL. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "role_permissions", joinColumns = @JoinColumn(name = "role_id"))
    @Column(name = "permission_code")
    private Set<String> permissions = new HashSet<>();
}
