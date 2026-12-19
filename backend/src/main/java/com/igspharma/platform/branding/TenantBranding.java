package com.igspharma.platform.branding;

import com.igspharma.common.tenant.TenantContext;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Identité visuelle de la pharmacie. Logos, couleurs et mentions : console.
 * Couleur des documents et bas de page : gérant.
 */
@Getter
@Setter
@Entity
@Table(name = "tenant_branding")
public class TenantBranding {

    @Id
    @Column(name = "tenant_id")
    private UUID tenantId;
    private String primaryColor;
    private String secondaryColor;
    private String documentColor;
    private UUID logoMediaId;
    private UUID logoMonoMediaId;
    /** Signature et cachet imprimés sur les factures, proformas, lettres et rapports (Administration › Organisation). */
    private UUID signatureMediaId;
    private UUID stampMediaId;
    private String signatureLabel;
    private String ownerName;
    private String legalMentions;
    private String footerText;
    @Column(nullable = false)
    private Instant updatedAt;
    private String updatedBy;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
        updatedBy = TenantContext.actorName();
    }
}
