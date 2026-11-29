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

/** Mouvement d'un compte client ou tiers payant (dû = charges - règlements - avoirs). */
@Getter
@Setter
@Entity
@Table(name = "account_movements")
public class AccountMovement extends TenantScoped {
    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.AccountType accountType;
    @Column(nullable = false)
    private UUID accountId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.AccountMovementType type;
    @Column(nullable = false)
    private long amount;
    private String method;
    private String reference;
    private UUID saleId;
    private UUID sessionId;
    private String comment;
    private String userName;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
}
