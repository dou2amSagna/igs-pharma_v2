package com.igspharma.hr.domain;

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

/**
 * Intervention de la RH sur les pointages, sans toucher aux pointages QR : ajout d'un pointage oublié (ADD), correction
 * de l'heure (EDIT), pointage écarté (VOID) ou anomalie vérifiée (VERIFY). {@code targetId} : pointage QR ou ajout visé.
 */
@Getter
@Setter
@Entity
@Table(name = "hr_punch_marks")
public class PunchMark extends TenantScoped {

    public enum Action { ADD, EDIT, VOID, VERIFY }

    public enum Kind { IN, OUT }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID employeeId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Action action;
    private UUID targetId;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private Instant recordedAt;
    private String reason;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
