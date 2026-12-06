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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Ticket de dispensation : préparation des médicaments d'un panier (file affichée au préparateur). */
@Getter
@Setter
@Entity
@Table(name = "dispensing_tickets")
public class DispensingTicket extends TenantScoped {

    public enum Status { PENDING, PREPARING, READY, SERVED, CANCELLED }

    /** Ligne à préparer : libellé, quantité, mention, ordonnance requise. */
    public record Line(String name, String quantity, String notes, boolean rx) {
    }

    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private String number;
    private UUID saleId;
    private String saleNumber;
    private String counterNumber;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Line> lines = new ArrayList<>();
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    private String notes;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(updatable = false)
    private String createdBy;
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
    private String updatedBy;
}
